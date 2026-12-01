package com.ezvezdov.muzlib.core;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Decorator that moves each finished track from the engine's folder to a
 * {@link TrackDestination}. The engine needs plain file paths (yt-dlp, ffmpeg), so it
 * always works in private storage; this class delivers the result to where the user
 * wants it. With no destination, tracks stay in the engine's folder.
 *
 * <p>A track that couldn't be delivered stays in the engine's folder, and the engine
 * remembers it as downloaded, so it won't fetch it again. Every download therefore ends by
 * delivering such leftovers, so they reach the destination once it works again.
 */
public final class ExportingDownloader implements MusicDownloader {

    private final MusicDownloader engine;
    private final Path engineLibrary;
    private final Supplier<TrackDestination> destination;

    /**
     * @param engine        the downloader doing the work
     * @param engineLibrary the folder the engine saves tracks in
     * @param destination   where tracks should end up, asked for at the start of every
     *                      download; may return null to leave them in the engine's folder
     */
    public ExportingDownloader(MusicDownloader engine, File engineLibrary, Supplier<TrackDestination> destination) {
        this.engine = engine;
        this.engineLibrary = engineLibrary.toPath().toAbsolutePath().normalize();
        this.destination = destination;
    }

    @Override
    public void prepare() throws MuzlibException {
        engine.prepare();
    }

    @Override
    public void setCookies(CookieSource source) {
        engine.setCookies(source);
    }

    @Override
    public List<SearchResult> search(SearchType type, String artist, String title) throws MuzlibException {
        return engine.search(type, artist, title);
    }

    @Override
    public List<SearchResult> searchAll(String query) throws MuzlibException {
        return engine.searchAll(query);
    }

    @Override
    public List<SearchResult> tracks(SearchResult result) throws MuzlibException {
        return engine.tracks(result);
    }

    @Override
    public AlbumPage albumPage(SearchResult album) throws MuzlibException {
        return engine.albumPage(album);
    }

    @Override
    public SongPage songPage(SearchResult song) throws MuzlibException {
        return engine.songPage(song);
    }

    @Override
    public String artistPicture(SearchResult artist) throws MuzlibException {
        return engine.artistPicture(artist);
    }

    @Override
    public AudioStream stream(SearchResult song) throws MuzlibException {
        return engine.stream(song);
    }

    @Override
    public ArtistPage artistPage(SearchResult artist) throws MuzlibException {
        return engine.artistPage(artist);
    }

    @Override
    public SearchResult resolveLink(String link) throws MuzlibException {
        return engine.resolveLink(link);
    }

    @Override
    public DownloadSummary download(SearchResult result, AudioFormat format, DownloadListener listener)
            throws MuzlibException {
        TrackDestination target = destination.get();
        if (target == null) {
            return engine.download(result, format, listener);
        }
        Exporter exporter = new Exporter(target, listener);
        DownloadSummary summary;
        try {
            summary = engine.download(result, format, exporter);
        } finally {
            deliverLeftovers(target);
        }
        // A track that downloaded but couldn't be delivered counts as failed
        return new DownloadSummary(summary.downloaded() - exporter.failures, summary.skipped(),
                summary.failed() + exporter.failures, summary.cancelled());
    }

    /**
     * Delivers audio files an earlier download left in the engine's folder because they
     * couldn't be saved then; ones that still can't be saved stay for next time.
     *
     * @return how many were delivered
     */
    int deliverLeftovers(TrackDestination target) {
        List<Path> leftovers;
        try (Stream<Path> files = Files.walk(engineLibrary)) {
            leftovers = files.filter(Files::isRegularFile)
                    .filter(ExportingDownloader::isTrack)
                    .filter(path -> !engineLibrary.relativize(path).startsWith(ENGINE_DATA))
                    .collect(Collectors.toList()); // Stream.toList() needs Android 14
        } catch (IOException | UncheckedIOException e) {
            return 0;
        }
        int delivered = 0;
        for (Path path : leftovers) {
            File track = path.toFile();
            try {
                target.save(track, relativePath(track));
                Files.delete(path);
                removeEmptyFolders(track.getParentFile());
                delivered++;
            } catch (IOException | RuntimeException e) {
                // Still can't be saved: it stays for the next download
            }
        }
        return delivered;
    }

    /** The engine's own data folder in its library (database, logs), never delivered. */
    private static final String ENGINE_DATA = ".muzlib";

    private static boolean isTrack(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        for (AudioFormat format : AudioFormat.values()) {
            if (name.endsWith("." + format.name().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** Where {@code track} goes inside the destination: its place in the engine's library. */
    String relativePath(File track) {
        Path path = track.toPath().toAbsolutePath().normalize();
        if (path.startsWith(engineLibrary)) {
            return engineLibrary.relativize(path).toString().replace(File.separatorChar, '/');
        }
        return track.getName();
    }

    /** Deletes {@code folder} and its parents while they're empty, up to the engine's library. */
    private void removeEmptyFolders(File folder) {
        File current = folder;
        while (current != null && current.toPath().toAbsolutePath().normalize().startsWith(engineLibrary)
                && !current.toPath().toAbsolutePath().normalize().equals(engineLibrary) && current.delete()) {
            current = current.getParentFile(); // delete() only succeeds on empty folders
        }
    }

    /** Passes events through, delivering each finished track first. */
    private final class Exporter implements DownloadListener {
        private final TrackDestination target;
        private final DownloadListener listener;
        int failures;

        Exporter(TrackDestination target, DownloadListener listener) {
            this.target = target;
            this.listener = listener;
        }

        @Override
        public void onTrackDownloaded(String title, String path) {
            File track = new File(path);
            try {
                String location = target.save(track, relativePath(track));
                // The engine's database remembers the track; the private copy isn't needed
                //noinspection ResultOfMethodCallIgnored
                track.delete();
                removeEmptyFolders(track.getParentFile());
                listener.onTrackDownloaded(title, location);
            } catch (IOException | RuntimeException e) {
                failures++;
                listener.onTrackFailed(title, "Couldn't save it to your music folder: " + e.getMessage());
            }
        }

        @Override
        public void onTrackStarted(String title, int index, int total) {
            listener.onTrackStarted(title, index, total);
        }

        @Override
        public void onProgress(Stage stage, long downloadedBytes, long totalBytes) {
            listener.onProgress(stage, downloadedBytes, totalBytes);
        }

        @Override
        public void onTrackSkipped(String title) {
            listener.onTrackSkipped(title);
        }

        @Override
        public void onTrackFailed(String title, String reason) {
            listener.onTrackFailed(title, reason);
        }

        @Override
        public boolean isCancelled() {
            return listener.isCancelled();
        }
    }
}
