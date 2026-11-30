package com.ezvezdov.muzlib.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.function.BiFunction;

public class DownloadQueueTest {

    /** Runs submitted downloads only when the test says so. */
    private static final class StepExecutor implements Executor {
        final Queue<Runnable> tasks = new ArrayDeque<>();

        @Override
        public void execute(Runnable task) {
            tasks.add(task);
        }

        void runNext() {
            tasks.remove().run();
        }
    }

    /** Downloads by calling a scripted function, recording the order. */
    private static final class FakeEngine implements MusicDownloader {
        final List<String> downloaded = new ArrayList<>();
        BiFunction<SearchResult, DownloadListener, DownloadSummary> script = (result, listener) -> {
            listener.onTrackStarted(result.name(), 1, 1);
            listener.onTrackDownloaded(result.name(), "/music/" + result.name());
            return new DownloadSummary(1, 0, 0, false);
        };
        MuzlibException failure;
        /** How many downloads throw {@link #failure}; negative for all of them. */
        int failuresLeft = -1;
        final java.util.Map<String, List<SearchResult>> albums = new java.util.HashMap<>();
        MuzlibException listFailure;

        @Override
        public List<SearchResult> tracks(SearchResult result) throws MuzlibException {
            if (listFailure != null) {
                throw listFailure;
            }
            return albums.get(result.id());
        }

        @Override
        public void setCookies(CookieSource source) {
        }

        @Override
        public List<SearchResult> search(SearchType type, String artist, String title) {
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
        public DownloadSummary download(SearchResult result, AudioFormat format, DownloadListener listener)
                throws MuzlibException {
            downloaded.add(result.name());
            if (failure != null && failuresLeft != 0) {
                failuresLeft--;
                throw failure;
            }
            return script.apply(result, listener);
        }
    }

    private FakeEngine engine;
    private StepExecutor worker;
    private StepExecutor lister;
    private long now = 1_000_000;
    private DownloadQueue queue;
    private final List<List<DownloadQueue.Item>> updates = new ArrayList<>();

    private static SearchResult song(String name) {
        return new SearchResult("SONG:" + name, SearchType.SONG, "Artist - " + name, name, "Artist", "", "", "", "");
    }

    @Before
    public void setUp() {
        engine = new FakeEngine();
        worker = new StepExecutor();
        lister = new StepExecutor();
        queue = new DownloadQueue(engine, worker, lister, () -> now);
        queue.addListener(updates::add);
    }

    private static SearchResult album(String name) {
        return new SearchResult("ALBUM:" + name, SearchType.ALBUM, "Artist - " + name, name, "Artist", "", "", "", "");
    }

    private List<String> names() {
        List<String> names = new ArrayList<>();
        for (DownloadQueue.Item item : queue.items()) {
            names.add(item.result().name() + ":" + item.state());
        }
        return names;
    }

    private DownloadQueue.State state(long id) {
        return queue.item(id).orElseThrow().state();
    }

    @Test
    public void downloadsOneAfterAnother() {
        long first = queue.add(song("A"), AudioFormat.OPUS);
        long second = queue.add(song("B"), AudioFormat.OPUS);

        assertEquals(DownloadQueue.State.DOWNLOADING, state(first));
        assertEquals(DownloadQueue.State.QUEUED, state(second));
        assertEquals(1, worker.tasks.size());

        worker.runNext();
        assertEquals(DownloadQueue.State.DONE, state(first));
        assertEquals(DownloadQueue.State.DOWNLOADING, state(second));
        assertEquals("/music/A", queue.item(first).orElseThrow().lastDownloaded());

        worker.runNext();
        assertEquals(DownloadQueue.State.DONE, state(second));
        assertEquals(List.of("A", "B"), engine.downloaded);
        assertTrue(worker.tasks.isEmpty());
    }

    @Test
    public void addingTheSameResultTwiceKeepsOneItem() {
        long first = queue.add(song("A"), AudioFormat.OPUS);
        assertEquals(first, queue.add(song("A"), AudioFormat.OPUS));
        assertEquals(1, queue.items().size());
    }

    @Test
    public void aFinishedResultCanBeQueuedAgain() {
        long first = queue.add(song("A"), AudioFormat.OPUS);
        worker.runNext();
        assertTrue(queue.add(song("A"), AudioFormat.OPUS) != first);
    }

    @Test
    public void removingAWaitingItemSkipsIt() {
        queue.add(song("A"), AudioFormat.OPUS);
        long second = queue.add(song("B"), AudioFormat.OPUS);
        queue.add(song("C"), AudioFormat.OPUS);

        queue.remove(second);
        worker.runNext();
        worker.runNext();

        assertEquals(List.of("A", "C"), engine.downloaded);
        assertTrue(queue.item(second).isEmpty());
    }

    @Test
    public void removingTheRunningItemCancelsIt() {
        engine.script = (result, listener) -> new DownloadSummary(0, 0, 0, listener.isCancelled());
        long first = queue.add(song("A"), AudioFormat.OPUS);

        queue.remove(first);
        assertTrue(queue.item(first).orElseThrow().cancelRequested());
        worker.runNext();

        assertEquals(DownloadQueue.State.CANCELLED, state(first));
    }

    @Test
    public void failuresAreKeptAndTheQueueGoesOn() {
        engine.script = (result, listener) -> {
            listener.onTrackStarted("t1", 1, 2);
            listener.onTrackDownloaded("t1", "/music/t1");
            listener.onTrackStarted("t2", 2, 2);
            listener.onTrackFailed("t2", "HTTP 403");
            return new DownloadSummary(1, 0, 1, false);
        };
        long first = queue.add(song("A"), AudioFormat.OPUS);
        long second = queue.add(song("B"), AudioFormat.OPUS);

        worker.runNext();

        DownloadQueue.Item item = queue.item(first).orElseThrow();
        assertEquals(DownloadQueue.State.FAILED, item.state());
        assertEquals(List.of("t2: HTTP 403"), item.failures());
        assertNull(item.error());
        assertEquals(100, item.percent(now));
        assertEquals(DownloadQueue.State.DOWNLOADING, state(second));
    }

    @Test
    public void anEngineErrorFailsTheItem() {
        engine.failure = new MuzlibException(MuzlibException.Kind.CONNECTION, "No connection");
        queue.setRetryDelays(); // fail straight away
        long first = queue.add(song("A"), AudioFormat.OPUS);

        worker.runNext();

        assertEquals(DownloadQueue.State.FAILED, state(first));
        assertEquals("No connection", queue.item(first).orElseThrow().error());
    }

    @Test
    public void progressMovesThroughEveryStepOfATrack() {
        List<Float> fractions = new ArrayList<>();
        List<SongProgress.Step> steps = new ArrayList<>();
        engine.script = (result, listener) -> {
            DownloadQueue.Item item = queue.items().get(0);
            steps.add(item.step());
            fractions.add(item.trackFraction(now));
            listener.onTrackStarted("t1", 1, 1);
            steps.add(queue.items().get(0).step());
            fractions.add(queue.items().get(0).trackFraction(now));
            listener.onProgress(Stage.DOWNLOADING, 500, 1000);
            item = queue.items().get(0);
            steps.add(item.step());
            assertEquals(50, item.stepPercent());
            fractions.add(item.trackFraction(now));
            listener.onProgress(Stage.CONVERTING, -1, -1);
            steps.add(queue.items().get(0).step());
            listener.onProgress(Stage.DOWNLOADING, 1000, 1000); // late byte report: steps only go forward
            steps.add(queue.items().get(0).step());
            return new DownloadSummary(1, 0, 0, false);
        };
        queue.add(song("A"), AudioFormat.OPUS);

        worker.runNext();

        assertEquals(List.of(SongProgress.Step.PREPARING, SongProgress.Step.FINDING_AUDIO,
                SongProgress.Step.DOWNLOADING, SongProgress.Step.CONVERTING, SongProgress.Step.CONVERTING), steps);
        assertEquals(0f, fractions.get(0), 0.001f);
        assertEquals(0.08f, fractions.get(1), 0.001f);
        assertEquals(0.84f, fractions.get(2), 0.001f);
        assertNull(queue.items().get(0).step());
    }

    @Test
    public void silentStepsMoveWithTimeAndTheEstimateLearns() {
        engine.script = (result, listener) -> {
            listener.onTrackStarted("t1", 1, 1);
            long expected = queue.items().get(0).stepExpectedMillis();
            now += expected / 2;
            // Half the expected time into finding the audio: half way through that step
            assertEquals(0.08f + 0.72f / 2, queue.items().get(0).trackFraction(now), 0.001f);
            now += expected * 10;
            // Much longer than expected: held just short of the step's end
            assertEquals(0.08f + 0.72f * SongProgress.MAX_ESTIMATE, queue.items().get(0).trackFraction(now), 0.001f);
            listener.onProgress(Stage.DOWNLOADING, 0, 1000);
            return new DownloadSummary(1, 0, 0, false);
        };
        queue.add(song("A"), AudioFormat.OPUS);
        long before = new SongProgress().expectedMillis(SongProgress.Step.FINDING_AUDIO);

        worker.runNext();

        queue.add(song("B"), AudioFormat.OPUS);
        engine.script = (result, listener) -> {
            listener.onTrackStarted("t2", 1, 1);
            // The first song took 10.5x the default: the next one expects longer
            assertTrue(queue.items().get(1).stepExpectedMillis() > before);
            return new DownloadSummary(1, 0, 0, false);
        };
        worker.runNext();
    }

    @Test
    public void progressIsReportedOncePerPercent() {
        engine.script = (result, listener) -> {
            listener.onTrackStarted("t1", 1, 2);
            listener.onProgress(Stage.DOWNLOADING, 500, 1000);
            listener.onProgress(Stage.DOWNLOADING, 501, 1000); // still 50 %
            listener.onProgress(Stage.CONVERTING, -1, -1);
            listener.onProgress(Stage.CONVERTING, -1, -1);     // nothing new
            return new DownloadSummary(1, 0, 0, false);
        };
        queue.add(song("A"), AudioFormat.OPUS);
        int before = updates.size();

        worker.runNext();

        // track started, 50 %, converting, finished
        assertEquals(before + 4, updates.size());
    }

    @Test
    public void clearFinishedKeepsWaitingAndRunningItems() {
        long first = queue.add(song("A"), AudioFormat.OPUS);
        worker.runNext();
        long second = queue.add(song("B"), AudioFormat.OPUS);
        long third = queue.add(song("C"), AudioFormat.OPUS);

        queue.clearFinished();

        assertTrue(queue.item(first).isEmpty());
        assertFalse(queue.item(second).isEmpty());
        assertFalse(queue.item(third).isEmpty());
    }

    @Test
    public void newListenersGetTheCurrentQueue() {
        queue.add(song("A"), AudioFormat.OPUS);
        List<List<DownloadQueue.Item>> received = new ArrayList<>();

        queue.addListener(received::add);

        assertEquals(1, received.size());
        assertEquals("A", received.get(0).get(0).result().name());
    }

    @Test
    public void anAlbumIsAddedAsItsTracks() {
        engine.albums.put("ALBUM:Discovery", List.of(song("One More Time"), song("Aerodynamic")));
        long placeholder = queue.add(album("Discovery"), AudioFormat.OPUS);

        assertEquals(DownloadQueue.State.ADDING, state(placeholder));
        assertTrue(worker.tasks.isEmpty());
        lister.runNext();

        assertEquals(List.of("One More Time:DOWNLOADING", "Aerodynamic:QUEUED"), names());
        assertEquals("ALBUM:Discovery", queue.items().get(0).source());
        assertTrue(queue.item(placeholder).isEmpty());
    }

    @Test
    public void albumTracksTakeThePlaceholdersPlace() {
        engine.albums.put("ALBUM:Discovery", List.of(song("One More Time"), song("Aerodynamic")));
        queue.add(song("Before"), AudioFormat.OPUS);
        queue.add(album("Discovery"), AudioFormat.OPUS);
        queue.add(song("After"), AudioFormat.OPUS);

        lister.runNext();

        assertEquals(List.of("Before:DOWNLOADING", "One More Time:QUEUED", "Aerodynamic:QUEUED", "After:QUEUED"),
                names());
    }

    @Test
    public void songsAlreadyQueuedArentAddedAgainWithAnAlbum() {
        engine.albums.put("ALBUM:Discovery", List.of(song("One More Time"), song("Aerodynamic")));
        queue.add(song("Aerodynamic"), AudioFormat.OPUS);
        queue.add(album("Discovery"), AudioFormat.OPUS);

        lister.runNext();

        assertEquals(List.of("Aerodynamic:DOWNLOADING", "One More Time:QUEUED"), names());
    }

    @Test
    public void removingAnAlbumWhileItsTracksAreListedDropsThem() {
        engine.albums.put("ALBUM:Discovery", List.of(song("One More Time")));
        long placeholder = queue.add(album("Discovery"), AudioFormat.OPUS);

        queue.remove(placeholder);
        lister.runNext();

        assertTrue(queue.items().isEmpty());
        assertTrue(worker.tasks.isEmpty());
    }

    @Test
    public void anAlbumThatCantBeListedFails() {
        engine.listFailure = new MuzlibException(MuzlibException.Kind.CONNECTION, "No connection");
        long placeholder = queue.add(album("Discovery"), AudioFormat.OPUS);

        lister.runNext();

        assertEquals(DownloadQueue.State.FAILED, state(placeholder));
        assertEquals("No connection", queue.item(placeholder).orElseThrow().error());
    }

    @Test
    public void stopAllRemovesWaitingItemsAndStopsTheRunningOne() {
        engine.script = (result, listener) -> new DownloadSummary(0, 0, 0, listener.isCancelled());
        long first = queue.add(song("A"), AudioFormat.OPUS);
        queue.add(song("B"), AudioFormat.OPUS);
        queue.add(album("Discovery"), AudioFormat.OPUS);

        queue.stopAll();
        worker.runNext();

        assertEquals(List.of("A:CANCELLED"), names());
        assertTrue(worker.tasks.isEmpty());
        assertEquals(DownloadQueue.State.CANCELLED, state(first));
    }

    @Test
    public void progressCountsSongs() {
        engine.albums.put("ALBUM:Discovery", List.of(song("A"), song("B"), song("C")));
        engine.failure = null;
        queue.add(album("Discovery"), AudioFormat.OPUS);
        queue.add(album("Pending"), AudioFormat.OPUS); // still being listed: not counted
        lister.runNext();
        worker.runNext(); // A done

        DownloadQueue.Progress progress = DownloadQueue.progress(queue.items(), now);

        assertEquals(3, progress.total());
        assertEquals(1, progress.finished());
        assertEquals(1, progress.done());
        assertEquals(33, progress.percent());
    }

    @Test
    public void aConnectionProblemIsRetriedBeforeTheSongFails() {
        engine.failure = new MuzlibException(MuzlibException.Kind.CONNECTION, "Failed to resolve music.youtube.com");
        engine.failuresLeft = 2;
        queue.setRetryDelays(0, 0);
        long id = queue.add(song("A"), AudioFormat.OPUS);

        worker.runNext();

        assertEquals(List.of("A", "A", "A"), engine.downloaded);
        assertEquals(DownloadQueue.State.DONE, state(id));
    }

    @Test
    public void aConnectionProblemFailsAfterTheLastRetry() {
        engine.failure = new MuzlibException(MuzlibException.Kind.CONNECTION, "No connection");
        queue.setRetryDelays(0);
        long id = queue.add(song("A"), AudioFormat.OPUS);

        worker.runNext();

        assertEquals(List.of("A", "A"), engine.downloaded);
        assertEquals(DownloadQueue.State.FAILED, state(id));
        assertEquals("No connection", queue.item(id).orElseThrow().error());
    }

    @Test
    public void otherErrorsAreNotRetried() {
        engine.failure = new MuzlibException(MuzlibException.Kind.LIBRARY, "Disk full");
        queue.setRetryDelays(0, 0);
        queue.add(song("A"), AudioFormat.OPUS);

        worker.runNext();

        assertEquals(List.of("A"), engine.downloaded);
    }

    // ---- Saving what's left, for after the process is ended ----

    /** Keeps saves in memory, as a file would. */
    private static final class MemoryStore implements QueueStore {
        List<DownloadQueue.Pending> stored = List.of();
        int saves;

        @Override
        public List<DownloadQueue.Pending> load() {
            return stored;
        }

        @Override
        public void save(List<DownloadQueue.Pending> pending) {
            stored = List.copyOf(pending);
            saves++;
        }
    }

    private static List<String> pendingNames(MemoryStore store) {
        List<String> names = new ArrayList<>();
        for (DownloadQueue.Pending pending : store.stored) {
            names.add(pending.result().name());
        }
        return names;
    }

    @Test
    public void savesWhatIsLeftToDownload() {
        MemoryStore store = new MemoryStore();
        queue.restoreFrom(store);

        queue.add(song("A"), AudioFormat.OPUS);
        queue.add(song("B"), AudioFormat.MP3);
        assertEquals(List.of("A", "B"), pendingNames(store));
        assertEquals(AudioFormat.MP3, store.stored.get(1).format());

        worker.runNext(); // A done
        assertEquals(List.of("B"), pendingNames(store));
        worker.runNext(); // B done
        assertEquals(List.of(), pendingNames(store));
    }

    @Test
    public void progressAloneDoesNotSave() {
        MemoryStore store = new MemoryStore();
        queue.restoreFrom(store);
        engine.script = (result, listener) -> {
            int before = store.saves;
            listener.onProgress(Stage.DOWNLOADING, 10, 100);
            listener.onProgress(Stage.DOWNLOADING, 50, 100);
            assertEquals(before, store.saves);
            return new DownloadSummary(1, 0, 0, false);
        };
        queue.add(song("A"), AudioFormat.OPUS);

        worker.runNext();
    }

    @Test
    public void restoresWhatAnEarlierProcessLeft() {
        MemoryStore store = new MemoryStore();
        store.stored = List.of(
                new DownloadQueue.Pending(song("A"), AudioFormat.OPUS, "ALBUM:X"),
                new DownloadQueue.Pending(song("B"), AudioFormat.M4A, null));

        queue.restoreFrom(store);

        assertEquals(List.of("A:DOWNLOADING", "B:QUEUED"), names());
        assertEquals("ALBUM:X", queue.items().get(0).source());
        assertEquals(AudioFormat.M4A, queue.items().get(1).format());
        assertTrue(queue.hasWork());
        worker.runNext();
        worker.runNext();
        assertEquals(List.of("A", "B"), engine.downloaded);
        assertFalse(queue.hasWork());
        assertEquals(List.of(), pendingNames(store));
    }

    @Test
    public void anAlbumStillBeingListedIsListedAgainAfterARestore() {
        engine.albums.put("ALBUM:X", List.of(song("A"), song("B")));
        MemoryStore store = new MemoryStore();
        store.stored = List.of(new DownloadQueue.Pending(album("X"), AudioFormat.OPUS, null));

        queue.restoreFrom(store);
        assertEquals(List.of("X:ADDING"), names());
        lister.runNext();

        assertEquals(List.of("A:DOWNLOADING", "B:QUEUED"), names());
        assertEquals(List.of("A", "B"), pendingNames(store));
    }

    @Test
    public void stoppedDownloadsAreNotRestored() {
        MemoryStore store = new MemoryStore();
        queue.restoreFrom(store);
        queue.add(song("A"), AudioFormat.OPUS);
        queue.add(song("B"), AudioFormat.OPUS);

        queue.stopAll();

        assertEquals(List.of("A"), pendingNames(store)); // still running until it stops
        engine.script = (result, listener) -> new DownloadSummary(0, 0, 0, listener.isCancelled());
        worker.runNext();
        assertEquals(List.of(), pendingNames(store));
    }

    // ---- Trying again ----

    @Test
    public void aFailedSongCanBeTriedAgain() {
        engine.failure = new MuzlibException(MuzlibException.Kind.LIBRARY, "Disk full");
        engine.failuresLeft = 1;
        long id = queue.add(song("A"), AudioFormat.OPUS);
        worker.runNext();
        assertEquals(DownloadQueue.State.FAILED, state(id));

        assertTrue(queue.retry(id));
        assertEquals(DownloadQueue.State.DOWNLOADING, state(id));
        assertNull(queue.item(id).orElseThrow().error());
        worker.runNext();

        assertEquals(DownloadQueue.State.DONE, state(id));
        assertEquals(List.of("A", "A"), engine.downloaded);
    }

    @Test
    public void anAlbumWhoseTracksCouldNotBeListedIsListedAgain() {
        engine.listFailure = new MuzlibException(MuzlibException.Kind.CONNECTION, "No connection");
        long id = queue.add(album("X"), AudioFormat.OPUS);
        lister.runNext();
        assertEquals(DownloadQueue.State.FAILED, state(id));

        engine.listFailure = null;
        engine.albums.put("ALBUM:X", List.of(song("A")));
        assertTrue(queue.retry(id));
        lister.runNext();

        assertEquals(List.of("A:DOWNLOADING"), names());
    }

    @Test
    public void onlyFailedOrStoppedItemsAreTriedAgain() {
        long running = queue.add(song("A"), AudioFormat.OPUS);
        long waiting = queue.add(song("B"), AudioFormat.OPUS);

        assertFalse(queue.retry(running));
        assertFalse(queue.retry(waiting));
        assertFalse(queue.retry(12345));
    }

    @Test
    public void anErrorFromTheServiceIsNotRetried() {
        engine.failure = new MuzlibException(MuzlibException.Kind.SERVICE, "No content returned by the server");
        queue.setRetryDelays(0, 0);
        long id = queue.add(song("A"), AudioFormat.OPUS);

        worker.runNext();

        assertEquals(List.of("A"), engine.downloaded);
        assertEquals(DownloadQueue.State.FAILED, state(id));
    }
}
