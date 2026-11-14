package com.ezvezdov.muzlib.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Downloads small preview images off the main thread, with an in-memory cache. */
final class ThumbnailLoader {

    private static final String TAG = "Muzlib";

    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> cache = new LruCache<>(32);

    /** Loads {@code url} and passes the image (or null on failure) to {@code onLoaded} on the main thread. */
    void load(String url, Consumer<Bitmap> onLoaded) {
        if (url == null || url.isEmpty()) {
            onLoaded.accept(null);
            return;
        }
        Bitmap cached = cache.get(url);
        if (cached != null) {
            onLoaded.accept(cached);
            return;
        }
        executor.execute(() -> {
            Bitmap bitmap = fetch(url);
            if (bitmap != null) {
                cache.put(url, bitmap);
            }
            main.post(() -> onLoaded.accept(bitmap));
        });
    }

    private static Bitmap fetch(String url) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(10_000);
            try (InputStream in = connection.getInputStream()) {
                return BitmapFactory.decodeStream(in);
            }
        } catch (IOException e) {
            Log.w(TAG, "Failed to load thumbnail " + url, e);
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    void shutdown() {
        executor.shutdownNow();
    }
}
