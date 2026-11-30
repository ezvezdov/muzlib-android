package com.ezvezdov.muzlib.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

public class ExportingDownloaderTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private static final SearchResult ALBUM =
            new SearchResult("id", SearchType.ALBUM, "t", "Album", "Artist", "", "", "", "");

    /** An engine that "downloads" the given files into its library. */
    private static final class FakeEngine implements MusicDownloader {
        final File library;
        final String[] tracks;

        FakeEngine(File library, String... tracks) {
            this.library = library;
            this.tracks = tracks;
        }

        @Override
        public void setCookies(CookieSource source) {
        }

        @Override
        public List<SearchResult> search(SearchType type, String artist, String title) {
            return List.of();
        }

        @Override
        public List<SearchResult> tracks(SearchResult result) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<SearchResult> searchAll(String query) {
            throw new UnsupportedOperationException();
        }

        @Override
        public AlbumPage albumPage(SearchResult album) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SongPage songPage(SearchResult song) {
            throw new UnsupportedOperationException();
        }

        @Override
        public String artistPicture(SearchResult artist) {
            throw new UnsupportedOperationException();
        }

        @Override
        public AudioStream stream(SearchResult song) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ArtistPage artistPage(SearchResult artist) {
            throw new UnsupportedOperationException();
        }

        @Override
        public SearchResult resolveLink(String link) {
            throw new UnsupportedOperationException();
        }

        @Override
        public DownloadSummary download(SearchResult result, AudioFormat format, DownloadListener listener) {
            for (String track : tracks) {
                File file = new File(library, track);
                try {
                    Files.createDirectories(file.getParentFile().toPath());
                    Files.writeString(file.toPath(), "audio");
                } catch (IOException e) {
                    throw new RuntimeException(e);
                }
                listener.onTrackDownloaded(track, file.getAbsolutePath());
            }
            return new DownloadSummary(tracks.length, 0, 0, false);
        }
    }

    /** Records what the decorator reports. */
    private static final class Recorder implements DownloadListener {
        final List<String> downloaded = new ArrayList<>();
        final List<String> failed = new ArrayList<>();

        @Override
        public void onTrackStarted(String title, int index, int total) {
        }

        @Override
        public void onProgress(Stage stage, long downloadedBytes, long totalBytes) {
        }

        @Override
        public void onTrackDownloaded(String title, String path) {
            downloaded.add(path);
        }

        @Override
        public void onTrackSkipped(String title) {
        }

        @Override
        public void onTrackFailed(String title, String reason) {
            failed.add(title);
        }
    }

    @Test
    public void movesTracksToTheDestinationKeepingTheirFolders() throws Exception {
        File library = temp.newFolder("engine");
        List<String> saved = new ArrayList<>();
        ExportingDownloader downloader = new ExportingDownloader(
                new FakeEngine(library, "Artist/[2001] Album/1. Song.opus"), library,
                () -> (track, relativePath) -> {
                    saved.add(relativePath);
                    return "content://music/" + relativePath;
                });
        Recorder recorder = new Recorder();

        DownloadSummary summary = downloader.download(ALBUM, AudioFormat.OPUS, recorder);

        assertEquals(List.of("Artist/[2001] Album/1. Song.opus"), saved);
        assertEquals(List.of("content://music/Artist/[2001] Album/1. Song.opus"), recorder.downloaded);
        assertFalse("private copy is removed", new File(library, "Artist/[2001] Album/1. Song.opus").exists());
        assertFalse("and its emptied folders", new File(library, "Artist").exists());
        assertTrue("but not the library itself", library.isDirectory());
        assertEquals(1, summary.downloaded());
    }

    @Test
    public void aTrackThatCannotBeSavedCountsAsFailed() throws Exception {
        File library = temp.newFolder("engine");
        ExportingDownloader downloader = new ExportingDownloader(
                new FakeEngine(library, "a.opus", "b.opus"), library,
                () -> (track, relativePath) -> {
                    if (relativePath.equals("a.opus")) {
                        throw new IOException("disk full");
                    }
                    return relativePath;
                });
        Recorder recorder = new Recorder();

        DownloadSummary summary = downloader.download(ALBUM, AudioFormat.OPUS, recorder);

        assertEquals(List.of("a.opus"), recorder.failed);
        assertEquals(1, summary.downloaded());
        assertEquals(1, summary.failed());
        assertTrue("unsaved track stays in private storage", new File(library, "a.opus").exists());
    }

    @Test
    public void withoutDestinationTracksStayInTheEngineLibrary() throws Exception {
        File library = temp.newFolder("engine");
        ExportingDownloader downloader = new ExportingDownloader(new FakeEngine(library, "a.opus"), library, () -> null);
        Recorder recorder = new Recorder();

        downloader.download(ALBUM, AudioFormat.OPUS, recorder);

        assertEquals(List.of(new File(library, "a.opus").getAbsolutePath()), recorder.downloaded);
        assertTrue(new File(library, "a.opus").exists());
    }
}
