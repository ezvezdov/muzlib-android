package com.ezvezdov.muzlib.core;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** The orders an artist's releases can be shown in. */
public enum ReleaseSort {
    NEWEST,
    OLDEST,
    MOST_POPULAR,
    LEAST_POPULAR,
    A_TO_Z,
    Z_TO_A;

    /** Returns the releases in this order; the list given isn't changed. */
    public List<Release> sort(List<Release> releases) {
        List<Release> sorted = new ArrayList<>(releases);
        sorted.sort(comparator());
        return sorted;
    }

    private Comparator<Release> comparator() {
        Comparator<Release> byPopularity = Comparator.comparingInt(Release::popularity);
        // Releases without a year go last either way
        Comparator<Release> unknownYearLast = Comparator.comparing(release -> release.year() == 0);
        // Language-aware, so accents and other alphabets sort as people expect
        Collator collator = Collator.getInstance();
        collator.setStrength(Collator.SECONDARY);
        Comparator<Release> byTitle = (a, b) -> collator.compare(a.album().name(), b.album().name());
        return switch (this) {
            case NEWEST -> unknownYearLast.thenComparing(Comparator.comparingInt(Release::year).reversed())
                    .thenComparing(byPopularity);
            case OLDEST -> unknownYearLast.thenComparingInt(Release::year).thenComparing(byPopularity);
            case MOST_POPULAR -> byPopularity;
            case LEAST_POPULAR -> byPopularity.reversed();
            case A_TO_Z -> byTitle.thenComparing(byPopularity);
            case Z_TO_A -> byTitle.reversed().thenComparing(byPopularity);
        };
    }
}
