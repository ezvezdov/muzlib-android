package com.ezvezdov.muzlib.ui;

import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.ezvezdov.muzlib.MuzlibApplication;
import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.DownloadListener;
import com.ezvezdov.muzlib.core.DownloadSummary;
import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.core.MuzlibException;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;
import com.ezvezdov.muzlib.core.Stage;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.textfield.TextInputLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Search and download screen. Knows only the {@link MusicDownloader} port; the
 * engine behind it is chosen in {@link MuzlibApplication}.
 *
 * <p>Work runs on a background thread owned by the activity; moving it to
 * WorkManager (so it survives the activity) is planned next.
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "Muzlib";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<SearchResult> results = new ArrayList<>();

    private MusicDownloader downloader;
    private MaterialButtonToggleGroup searchType;
    private EditText artist;
    private EditText title;
    private TextInputLayout titleLayout;
    private Button search;
    private Button download;
    private ListView resultList;
    private ArrayAdapter<String> resultAdapter;
    private TextView status;
    private LinearProgressIndicator progress;
    private TextView log;
    private ScrollView logScroll;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        downloader = ((MuzlibApplication) getApplication()).downloader();

        searchType = findViewById(R.id.search_type);
        artist = findViewById(R.id.artist);
        title = findViewById(R.id.title);
        titleLayout = findViewById(R.id.title_layout);
        search = findViewById(R.id.search);
        download = findViewById(R.id.download);
        resultList = findViewById(R.id.results);
        status = findViewById(R.id.status);
        progress = findViewById(R.id.progress);
        log = findViewById(R.id.log);
        logScroll = findViewById(R.id.log_scroll);

        resultAdapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_single_choice);
        resultList.setAdapter(resultAdapter);
        resultList.setOnItemClickListener((parent, view, position, id) -> download.setEnabled(true));

        searchType.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) {
                return;
            }
            titleLayout.setVisibility(checkedId == R.id.type_artist ? View.GONE : View.VISIBLE);
            titleLayout.setHint(checkedId == R.id.type_album ? R.string.album_hint : R.string.song_hint);
        });
        search.setOnClickListener(v -> onSearch());
        download.setOnClickListener(v -> onDownload());

        worker.execute(() -> {
            try {
                downloader.prepare();
                ui(() -> {
                    status.setText(R.string.ready);
                    search.setEnabled(true);
                });
            } catch (MuzlibException e) {
                showError(e);
            }
        });
    }

    private SearchType selectedType() {
        int checked = searchType.getCheckedButtonId();
        if (checked == R.id.type_album) {
            return SearchType.ALBUM;
        }
        if (checked == R.id.type_artist) {
            return SearchType.ARTIST;
        }
        return SearchType.SONG;
    }

    private void onSearch() {
        SearchType type = selectedType();
        String artistName = artist.getText().toString().trim();
        String titleText = title.getText().toString().trim();
        setBusy(true);
        status.setText(R.string.searching);
        results.clear();
        resultAdapter.clear();

        worker.execute(() -> {
            try {
                List<SearchResult> found = downloader.search(type, artistName, titleText);
                ui(() -> {
                    results.addAll(found);
                    for (SearchResult result : found) {
                        resultAdapter.add(result.title());
                    }
                    resultList.clearChoices();
                    status.setText(found.isEmpty() ? getString(R.string.no_results)
                            : getString(R.string.pick_result, found.size()));
                    setBusy(false);
                });
            } catch (MuzlibException e) {
                showError(e);
            }
        });
    }

    private void onDownload() {
        int position = resultList.getCheckedItemPosition();
        if (position == ListView.INVALID_POSITION) {
            return;
        }
        SearchResult selected = results.get(position);
        setBusy(true);
        appendLog("Downloading " + selected.title());

        worker.execute(() -> {
            try {
                DownloadSummary summary = downloader.download(selected, new ScreenListener());
                ui(() -> {
                    status.setText(getString(R.string.download_done,
                            summary.downloaded(), summary.skipped(), summary.failed()));
                    progress.setVisibility(View.INVISIBLE);
                    setBusy(false);
                });
            } catch (MuzlibException e) {
                showError(e);
            }
        });
    }

    /** Shows download progress; called on the worker thread. */
    private final class ScreenListener implements DownloadListener {
        @Override
        public void onTrackStarted(String title, int index, int total) {
            ui(() -> {
                status.setText(total > 0 ? getString(R.string.track_progress, index, total)
                        : getString(R.string.track_progress_unknown, index));
                progress.setIndeterminate(true);
                progress.setVisibility(View.VISIBLE);
            });
            appendLog("[" + index + "] " + title);
        }

        @Override
        public void onProgress(Stage stage, long downloadedBytes, long totalBytes) {
            ui(() -> {
                if (stage == Stage.DOWNLOADING && totalBytes > 0) {
                    progress.setIndeterminate(false);
                    progress.setProgressCompat((int) (downloadedBytes * 100 / totalBytes), true);
                } else {
                    progress.setIndeterminate(true);
                }
            });
            if (stage != Stage.DOWNLOADING) {
                appendLog("    " + stage.name().toLowerCase());
            }
        }

        @Override
        public void onTrackDownloaded(String title, String path) {
            appendLog("    saved " + path);
        }

        @Override
        public void onTrackSkipped(String title) {
            appendLog("    already in library");
        }

        @Override
        public void onTrackFailed(String title, String reason) {
            appendLog("    FAILED: " + reason);
        }
    }

    private void setBusy(boolean busy) {
        search.setEnabled(!busy);
        download.setEnabled(!busy && resultList.getCheckedItemPosition() != ListView.INVALID_POSITION);
    }

    private void showError(MuzlibException e) {
        Log.e(TAG, e.getKind() + ": " + e.getMessage(), e);
        ui(() -> {
            status.setText(getString(R.string.error, e.getMessage()));
            progress.setVisibility(View.INVISIBLE);
            setBusy(false);
        });
        appendLog(e.getKind() + " error: " + e.getMessage());
    }

    private void appendLog(String line) {
        Log.i(TAG, line);
        ui(() -> {
            log.append(line + "\n");
            logScroll.post(() -> logScroll.fullScroll(ScrollView.FOCUS_DOWN));
        });
    }

    private void ui(Runnable action) {
        runOnUiThread(action);
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
