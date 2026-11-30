package com.ezvezdov.muzlib.storage;

import android.util.Log;

import com.ezvezdov.muzlib.core.AudioFormat;
import com.ezvezdov.muzlib.core.DownloadQueue;
import com.ezvezdov.muzlib.core.QueueStore;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Adapter for the {@link QueueStore} port: what's left to download, as a JSON file in app
 * storage. Results are stored with their stable ids ({@code SONG:<videoId>}), which the
 * engine can look up again in a new process. Writes happen in order on a background thread;
 * each replaces the file atomically, so a crash never leaves half a file.
 */
public final class JsonQueueStore implements QueueStore {

    private static final String TAG = "JsonQueueStore";

    private final File file;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> new Thread(r, "muzlib-queue-store"));

    public JsonQueueStore(File file) {
        this.file = file;
    }

    @Override
    public List<DownloadQueue.Pending> load() {
        List<DownloadQueue.Pending> pending = new ArrayList<>();
        if (!file.isFile()) {
            return pending;
        }
        try {
            JSONArray items = new JSONArray(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.getJSONObject(i);
                pending.add(new DownloadQueue.Pending(result(item.getJSONObject("result")),
                        AudioFormat.valueOf(item.getString("format")),
                        item.isNull("source") ? null : item.getString("source")));
            }
        } catch (IOException | JSONException | IllegalArgumentException e) {
            // A damaged file loses the queue, not the app
            Log.w(TAG, "Couldn't read the saved download queue", e);
            pending.clear();
        }
        return pending;
    }

    @Override
    public void save(List<DownloadQueue.Pending> pending) {
        String json;
        try {
            JSONArray items = new JSONArray();
            for (DownloadQueue.Pending item : pending) {
                items.put(new JSONObject()
                        .put("result", json(item.result()))
                        .put("format", item.format().name())
                        .put("source", item.source() == null ? JSONObject.NULL : item.source()));
            }
            json = items.toString();
        } catch (JSONException e) {
            Log.w(TAG, "Couldn't save the download queue", e);
            return;
        }
        writer.execute(() -> write(json));
    }

    private void write(String json) {
        File temporary = new File(file.getPath() + ".tmp");
        try {
            Files.write(temporary.toPath(), json.getBytes(StandardCharsets.UTF_8));
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Log.w(TAG, "Couldn't save the download queue", e);
        }
    }

    private static JSONObject json(SearchResult result) throws JSONException {
        return new JSONObject()
                .put("id", result.id())
                .put("type", result.type().name())
                .put("title", result.title())
                .put("name", result.name())
                .put("artists", result.artists())
                .put("album", result.album())
                .put("thumbnail", result.thumbnailUrl())
                .put("info", result.info())
                .put("link", result.link());
    }

    private static SearchResult result(JSONObject json) throws JSONException {
        return new SearchResult(json.getString("id"), SearchType.valueOf(json.getString("type")),
                json.optString("title"), json.optString("name"), json.optString("artists"),
                json.optString("album"), json.optString("thumbnail"), json.optString("info"),
                json.optString("link"));
    }
}
