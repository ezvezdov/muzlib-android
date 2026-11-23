package com.ezvezdov.muzlib.core;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** The orders an artist page's albums, singles and songs can be shown in. */
public enum ReleaseSort {
    NEWEST,
    OLDEST,
    MOST_POPULAR,
    LEAST_POPULAR,
    A_TO_Z,
    Z_TO_A;

    /** What an order sorts by. */
    public enum Field {
        NAME,
        YEAR,
        POPULARITY
    }

    public Field field() {
        return switch (this) {
            case NEWEST, OLDEST -> Field.YEAR;
            case MOST_POPULAR, LEAST_POPULAR -> Field.POPULARITY;
            case A_TO_Z, Z_TO_A -> Field.NAME;
        };
    }

    /**
     * Whether the order goes from high to low: newest first, most popular first, or Z to A.
     */
    public boolean descending() {
        return this == NEWEST || this == MOST_POPULAR || this == Z_TO_A;
    }

    /** The order for a field and direction. */
    public static ReleaseSort of(Field field, boolean descending) {
        return switch (field) {
            case YEAR -> descending ? NEWEST : OLDEST;
            case POPULARITY -> descending ? MOST_POPULAR : LEAST_POPULAR;
            case NAME -> descending ? Z_TO_A : A_TO_Z;
        };
    }

    /** Returns the releases in this order; the list given isn't changed. */
    public List<Ranked> sort(List<Ranked> releases) {
        List<Ranked> sorted = new ArrayList<>(releases);
        sorted.sort(comparator());
        return sorted;
    }

    private Comparator<Ranked> comparator() {
        Comparator<Ranked> byPopularity = Comparator.comparingInt(Ranked::popularity);
        // Releases without a year go last either way
        Comparator<Ranked> unknownYearLast = Comparator.comparing(release -> release.year() == 0);
        // Language-aware, so accents and other alphabets sort as people expect
        Collator collator = Collator.getInstance();
        collator.setStrength(Collator.SECONDARY);
        Comparator<Ranked> byTitle = (a, b) -> collator.compare(a.result().name(), b.result().name());
        return switch (this) {
            case NEWEST -> unknownYearLast.thenComparing(Comparator.comparingInt(Ranked::year).reversed())
                    .thenComparing(byPopularity);
            case OLDEST -> unknownYearLast.thenComparingInt(Ranked::year).thenComparing(byPopularity);
            case MOST_POPULAR -> byPopularity;
            case LEAST_POPULAR -> byPopularity.reversed();
            case A_TO_Z -> byTitle.thenComparing(byPopularity);
            case Z_TO_A -> byTitle.reversed().thenComparing(byPopularity);
        };
    }
}
