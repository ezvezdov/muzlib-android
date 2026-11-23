package com.ezvezdov.muzlib.core;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class ReleaseSortTest {

    private static Ranked release(String name, int year, int popularity) {
        return new Ranked(new SearchResult("ALBUM:" + name, SearchType.ALBUM, name, name, "Daft Punk", "", "", "", ""),
                year, popularity);
    }

    private static final List<Ranked> RELEASES = List.of(
            release("Homework", 1997, 3),
            release("Random Access Memories", 2013, 0),
            release("Discovery", 2001, 1),
            release("Unknown", 0, 4),
            release("Alive 2007", 2007, 2));

    private static List<String> names(List<Ranked> releases) {
        List<String> names = new ArrayList<>();
        for (Ranked release : releases) {
            names.add(release.result().name());
        }
        return names;
    }

    @Test
    public void byYear() {
        assertEquals(List.of("Random Access Memories", "Alive 2007", "Discovery", "Homework", "Unknown"),
                names(ReleaseSort.NEWEST.sort(RELEASES)));
        assertEquals(List.of("Homework", "Discovery", "Alive 2007", "Random Access Memories", "Unknown"),
                names(ReleaseSort.OLDEST.sort(RELEASES)));
    }

    @Test
    public void byPopularity() {
        assertEquals(List.of("Random Access Memories", "Discovery", "Alive 2007", "Homework", "Unknown"),
                names(ReleaseSort.MOST_POPULAR.sort(RELEASES)));
        assertEquals(List.of("Unknown", "Homework", "Alive 2007", "Discovery", "Random Access Memories"),
                names(ReleaseSort.LEAST_POPULAR.sort(RELEASES)));
    }

    @Test
    public void alphabetically() {
        assertEquals(List.of("Alive 2007", "Discovery", "Homework", "Random Access Memories", "Unknown"),
                names(ReleaseSort.A_TO_Z.sort(RELEASES)));
        assertEquals(List.of("Unknown", "Random Access Memories", "Homework", "Discovery", "Alive 2007"),
                names(ReleaseSort.Z_TO_A.sort(RELEASES)));
    }

    @Test
    public void alphabeticalOrderIgnoresCaseAndKnowsOtherAlphabets() {
        List<Ranked> releases = List.of(release("ужас", 2020, 0), release("Zebra", 2020, 1),
                release("apple", 2020, 2), release("Банк", 2020, 3));
        List<String> sorted = names(ReleaseSort.A_TO_Z.sort(releases));
        assertEquals(List.of("apple", "Zebra"), sorted.subList(0, 2));
        assertEquals(List.of("Банк", "ужас"), sorted.subList(2, 4));
    }

    @Test
    public void sameYearKeepsPopularityOrder() {
        List<Ranked> releases = List.of(release("B", 2005, 5), release("A", 2005, 1));
        assertEquals(List.of("A", "B"), names(ReleaseSort.NEWEST.sort(releases)));
    }

    @Test
    public void sortingLeavesTheGivenListAlone() {
        List<Ranked> releases = new ArrayList<>(RELEASES);
        ReleaseSort.A_TO_Z.sort(releases);
        assertEquals(RELEASES, releases);
    }

    @Test
    public void anArtistPageSortsAlbumsSinglesAndSongs() {
        Ranked song = new Ranked(new SearchResult("SONG:a", SearchType.SONG, "a", "Around the World", "Daft Punk",
                "Homework", "", "", ""), 1997, 0);
        Ranked newerSong = new Ranked(new SearchResult("SONG:b", SearchType.SONG, "b", "Get Lucky", "Daft Punk",
                "RAM", "", "", ""), 2013, 1);
        ArtistPage page = new ArtistPage(RELEASES, List.of(), List.of(song, newerSong), "");

        ArtistPage sorted = page.sorted(ReleaseSort.NEWEST);

        assertEquals(List.of("Get Lucky", "Around the World"), names(sorted.songs()));
        assertEquals("Random Access Memories", sorted.albums().get(0).result().name());
    }

    @Test
    public void everyOrderIsAFieldAndADirection() {
        for (ReleaseSort sort : ReleaseSort.values()) {
            assertEquals(sort, ReleaseSort.of(sort.field(), sort.descending()));
        }
        assertEquals(ReleaseSort.NEWEST, ReleaseSort.of(ReleaseSort.Field.YEAR, true));
        assertEquals(ReleaseSort.MOST_POPULAR, ReleaseSort.of(ReleaseSort.Field.POPULARITY, true));
        assertEquals(ReleaseSort.A_TO_Z, ReleaseSort.of(ReleaseSort.Field.NAME, false));
    }
}
