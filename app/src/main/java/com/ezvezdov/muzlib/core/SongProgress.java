package com.ezvezdov.muzlib.core;

/**
 * Estimates how far a song download has got, through all its steps.
 *
 * <p>Most of a download's time goes to steps that report nothing: on a phone, finding the
 * audio (yt-dlp solving YouTube's JavaScript challenge) takes most of a minute, while the
 * audio itself arrives in a second or two. So every step gets a share of the song's
 * progress, and within a silent step the estimate moves with the time it has taken, using
 * how long the step took before. It stops at 95 % of the step until the step really
 * ends, so it never claims to be further than it is.
 *
 * <p>Thread-safe; one instance learns from every song the queue downloads.
 */
public final class SongProgress {

    /** A song download's steps, in order. */
    public enum Step {
        /** Getting the song's metadata, lyrics and cover. */
        PREPARING(0f, 6_000),
        /** yt-dlp finding the audio stream; by far the longest step. */
        FINDING_AUDIO(0.08f, 30_000),
        /** The audio arriving; reports how much has. */
        DOWNLOADING(0.80f, 3_000),
        CONVERTING(0.88f, 3_000),
        /** Writing metadata, cover art and lyrics. */
        TAGGING(0.94f, 1_000),
        /** Moving the file into the library. */
        SAVING(0.98f, 1_000);

        final float start;
        final long defaultMillis;

        Step(float start, long defaultMillis) {
            this.start = start;
            this.defaultMillis = defaultMillis;
        }

        float end() {
            return ordinal() + 1 < values().length ? values()[ordinal() + 1].start : 1f;
        }

        /** The step an engine progress event belongs to. */
        static Step of(Stage stage) {
            return switch (stage) {
                case DOWNLOADING -> DOWNLOADING;
                case CONVERTING -> CONVERTING;
                case TAGGING -> TAGGING;
                case DONE -> SAVING;
            };
        }
    }

    /** How far into a silent step the estimate may go before the step really ends. */
    static final float MAX_ESTIMATE = 0.95f;

    private final long[] expected = new long[Step.values().length];

    public SongProgress() {
        for (Step step : Step.values()) {
            expected[step.ordinal()] = step.defaultMillis;
        }
    }

    /** How long a step is expected to take. */
    public synchronized long expectedMillis(Step step) {
        return expected[step.ordinal()];
    }

    /** Records how long a step took; the estimate follows recent songs. */
    synchronized void learn(Step step, long millis) {
        if (millis > 0) {
            int i = step.ordinal();
            expected[i] = (expected[i] + millis) / 2;
        }
    }

    /**
     * How far into the song a download is, 0..1.
     *
     * @param step            the current step
     * @param downloadPercent for {@link Step#DOWNLOADING}, how much audio has arrived
     *                        (0..100), or -1 if unknown
     * @param elapsedMillis   time spent in the current step
     * @param expectedMillis  time the step is expected to take
     */
    public static float fraction(Step step, int downloadPercent, long elapsedMillis, long expectedMillis) {
        float within;
        if (step == Step.DOWNLOADING && downloadPercent >= 0) {
            within = downloadPercent / 100f;
        } else {
            within = Math.min(MAX_ESTIMATE, Math.max(0, elapsedMillis) / (float) Math.max(1, expectedMillis));
        }
        return step.start + (step.end() - step.start) * within;
    }
}
