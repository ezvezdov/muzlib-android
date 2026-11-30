package com.ezvezdov.muzlib.work;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.core.app.NotificationCompat;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.ForegroundInfo;
import androidx.work.OneTimeWorkRequest;
import androidx.work.OutOfQuotaPolicy;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.ezvezdov.muzlib.MuzlibApplication;
import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.DownloadQueue;
import com.ezvezdov.muzlib.ui.MainActivity;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Keeps downloads going in the background: a WorkManager worker that runs in the foreground
 * (a "data sync" foreground service with a progress notification) for as long as the
 * {@link DownloadQueue} has work, so Android doesn't end the app mid-download when it's left.
 *
 * <p>The worker supervises the queue rather than downloading itself: the embedded Python
 * engine must be used from one thread, which the queue (and the engine adapter) already
 * guarantee. If Android ends the process anyway, WorkManager starts the worker again in a
 * new process; the app then restores the queue from its {@code QueueStore} and carries on.
 */
public class DownloadWorker extends Worker {

    private static final String TAG = "DownloadWorker";
    private static final String WORK = "downloads";
    private static final String CHANNEL = "downloads";
    private static final int NOTIFICATION = 2001;
    private static final int SUMMARY = 2002;
    /** How often the notification's estimated progress moves while nothing else changes. */
    private static final long TICK_SECONDS = 1;

    /** What the notification and the work's progress last showed, to skip unchanged updates. */
    private String shown = "";

    /**
     * Makes sure a worker runs: one after the current one if it's finishing, so work added at
     * that moment isn't left without one.
     */
    public static void start(Context context) {
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE,
                new OneTimeWorkRequest.Builder(DownloadWorker.class)
                        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                        .build());
    }

    public DownloadWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        DownloadQueue queue = ((MuzlibApplication) getApplicationContext()).downloadQueue();
        if (!queue.hasWork()) {
            return Result.success();
        }
        try {
            setForegroundAsync(foregroundInfo(queue)).get();
        } catch (Exception e) {
            // E.g. not allowed right now; the downloads still run while the app is alive
            Log.w(TAG, "Couldn't run in the foreground", e);
        }
        CountDownLatch idle = new CountDownLatch(1);
        DownloadQueue.Listener listener = items -> {
            if (!queue.hasWork()) {
                idle.countDown();
            }
        };
        queue.addListener(listener);
        try {
            while (!idle.await(TICK_SECONDS, TimeUnit.SECONDS) && !isStopped()) {
                // Redraw the notification: the estimate moves without the queue changing
                notifyProgress(queue);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            queue.removeListener(listener);
        }
        if (queue.hasWork()) {
            // Stopped by the system (e.g. a time limit): run again later
            return Result.retry();
        }
        showSummary(queue.items());
        return Result.success();
    }

    @NonNull
    @Override
    public ForegroundInfo getForegroundInfo() {
        return foregroundInfo(((MuzlibApplication) getApplicationContext()).downloadQueue());
    }

    private ForegroundInfo foregroundInfo(DownloadQueue queue) {
        Notification notification = progressNotification(queue);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return new ForegroundInfo(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        }
        return new ForegroundInfo(NOTIFICATION, notification);
    }

    /**
     * Updates the notification and the work's progress, only when they change: progress is
     * written to WorkManager's database, and the system rate-limits notification updates.
     */
    private void notifyProgress(DownloadQueue queue) {
        List<DownloadQueue.Item> items = queue.items();
        DownloadQueue.Progress progress = DownloadQueue.progress(items, queue.now());
        String current = progress.finished() + "/" + progress.total() + "/" + progress.percent() + "/" + currentSong(items);
        if (current.equals(shown)) {
            return;
        }
        shown = current;
        manager().notify(NOTIFICATION, progressNotification(queue));
        setProgressAsync(new Data.Builder()
                .putInt("finished", progress.finished())
                .putInt("total", progress.total())
                .putInt("percent", progress.percent())
                .build());
    }

    /** "Downloading 3 of 12", the current song, a progress bar, and Stop. */
    private Notification progressNotification(DownloadQueue queue) {
        Context context = getApplicationContext();
        List<DownloadQueue.Item> items = queue.items();
        DownloadQueue.Progress progress = DownloadQueue.progress(items, queue.now());
        String current = currentSong(items);
        String title = progress.total() == 0
                ? context.getString(R.string.downloads_preparing)
                : context.getString(R.string.downloads_progress,
                        Math.min(progress.finished() + 1, progress.total()), progress.total());
        PendingIntent stop = PendingIntent.getBroadcast(context, 0,
                new Intent(context, StopDownloadsReceiver.class), PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(context, channel())
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(title)
                .setContentText(current)
                .setProgress(100, progress.percent(), progress.total() == 0)
                .setContentIntent(openApp())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(R.drawable.ic_close, context.getString(R.string.downloads_stop), stop)
                .build();
    }

    /** The song being downloaded, or "". */
    private static String currentSong(List<DownloadQueue.Item> items) {
        for (DownloadQueue.Item item : items) {
            if (item.state() == DownloadQueue.State.DOWNLOADING) {
                return item.currentTrack().isEmpty() ? item.result().name() : item.currentTrack();
            }
        }
        return "";
    }

    /** When downloads end while the app isn't on screen: "12 songs downloaded, 1 failed". */
    private void showSummary(List<DownloadQueue.Item> items) {
        DownloadQueue.Progress progress = DownloadQueue.progress(items, 0);
        if (progress.done() + progress.failed() == 0 || inForeground()) {
            return;
        }
        Context context = getApplicationContext();
        String text = context.getResources().getQuantityString(R.plurals.downloads_done, progress.done(), progress.done());
        if (progress.failed() > 0) {
            text += ", " + context.getResources().getQuantityString(R.plurals.downloads_failed,
                    progress.failed(), progress.failed());
        }
        manager().notify(SUMMARY, new NotificationCompat.Builder(context, channel())
                .setSmallIcon(R.drawable.ic_download)
                .setContentTitle(text)
                .setContentIntent(openApp())
                .setAutoCancel(true)
                .build());
    }

    private static boolean inForeground() {
        ActivityManager.RunningAppProcessInfo state = new ActivityManager.RunningAppProcessInfo();
        ActivityManager.getMyMemoryState(state);
        return state.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
    }

    private PendingIntent openApp() {
        Context context = getApplicationContext();
        return PendingIntent.getActivity(context, 0,
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private NotificationManager manager() {
        return getApplicationContext().getSystemService(NotificationManager.class);
    }

    /** The low-importance "Downloads" channel (no sound), created on first use. */
    private String channel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager().getNotificationChannel(CHANNEL) == null) {
            Context context = getApplicationContext();
            NotificationChannel channel = new NotificationChannel(CHANNEL,
                    context.getString(R.string.downloads_channel), NotificationManager.IMPORTANCE_LOW);
            channel.setDescription(context.getString(R.string.downloads_channel_description));
            manager().createNotificationChannel(channel);
        }
        return CHANNEL;
    }
}
