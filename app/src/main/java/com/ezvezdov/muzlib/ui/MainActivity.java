package com.ezvezdov.muzlib.ui;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.Html;
import android.text.TextUtils;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.RadioGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.ezvezdov.muzlib.MuzlibApplication;
import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.AudioFormat;
import com.ezvezdov.muzlib.core.DownloadListener;
import com.ezvezdov.muzlib.core.DownloadSummary;
import com.ezvezdov.muzlib.core.MusicDownloader;
import com.ezvezdov.muzlib.core.MuzlibException;
import com.ezvezdov.muzlib.core.SearchResult;
import com.ezvezdov.muzlib.core.SearchType;
import com.ezvezdov.muzlib.core.Stage;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.radiobutton.MaterialRadioButton;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Search and download screen, modelled on muzlib-desktop: one page that moves through
 * the phases setup → result preview → downloading → done. Knows only the
 * {@link MusicDownloader} port; the engine behind it is chosen in {@link MuzlibApplication}.
 *
 * <p>Work runs on a background thread owned by the activity; moving it to
 * WorkManager (so it survives the activity) is planned next.
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "Muzlib";

    /** The page's phases, as in muzlib-desktop. */
    private enum Phase { SETUP, RESULTS, DOWNLOADING, DONE }

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<SearchResult> results = new ArrayList<>();
    private ThumbnailLoader thumbnails;

    private MusicDownloader downloader;
    private boolean engineReady;
    private Phase phase = Phase.SETUP;
    private boolean searching;
    /** Incremented by every search, download and cancel; callbacks of older operations are ignored. */
    private volatile int operation;
    private int resultIndex;
    private AudioFormat audioFormat = AudioFormat.M4A;
    private File lastDownloaded;

    private MaterialAutoCompleteTextView audioFormatView;
    private RadioGroup searchType;
    private EditText artist;
    private EditText album;
    private EditText song;
    private View albumLayout;
    private View songLayout;
    private Button search;
    private CircularProgressIndicator searchBusy;
    private TextView engineStatus;
    private Button searchCancel;
    private TextView error;
    private View resultContainer;
    private ImageView previewImage;
    private TextView previewText;
    private View resultNavigation;
    private Button download;
    private View progressContainer;
    private CircularProgressIndicator downloadBusy;
    private LinearProgressIndicator progress;
    private TextView progressPercent;
    private TextView progressCount;
    private TextView trackName;
    private TextView trackErrors;
    private Button openMusic;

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

        MuzlibApplication app = (MuzlibApplication) getApplication();
        downloader = app.downloader();
        thumbnails = new ThumbnailLoader();
        bindViews();

        ((TextView) findViewById(R.id.library_path)).setText(app.libraryDir().getAbsolutePath());

        AudioFormat[] formats = AudioFormat.values();
        String[] labels = new String[formats.length];
        for (int i = 0; i < formats.length; i++) {
            labels[i] = formats[i].extension();
        }
        audioFormatView.setSimpleItems(labels);
        audioFormatView.setText(audioFormat.extension(), false);
        audioFormatView.setOnItemClickListener((parent, view, position, id) -> audioFormat = formats[position]);

        searchType.setOnCheckedChangeListener((group, checkedId) -> {
            albumLayout.setVisibility(checkedId == R.id.type_album ? View.VISIBLE : View.GONE);
            songLayout.setVisibility(checkedId == R.id.type_song ? View.VISIBLE : View.GONE);
            emphasizeCheckedType();
        });
        emphasizeCheckedType();

        search.setOnClickListener(v -> onSearch());
        searchCancel.setOnClickListener(v -> cancel());
        findViewById(R.id.previous_result).setOnClickListener(v -> showResult(resultIndex - 1));
        findViewById(R.id.next_result).setOnClickListener(v -> showResult(resultIndex + 1));
        download.setOnClickListener(v -> onDownload());
        findViewById(R.id.download_cancel).setOnClickListener(v -> cancel());
        openMusic.setOnClickListener(v -> openLastDownloaded());

        render();
        worker.execute(() -> {
            try {
                downloader.prepare();
                ui(() -> {
                    engineReady = true;
                    engineStatus.setText("");
                    render();
                });
            } catch (MuzlibException e) {
                Log.e(TAG, "Engine failed to start", e);
                ui(() -> engineStatus.setText(e.getMessage()));
            }
        });
    }

    private void bindViews() {
        audioFormatView = findViewById(R.id.audio_format);
        searchType = findViewById(R.id.search_type);
        artist = findViewById(R.id.artist);
        album = findViewById(R.id.album);
        song = findViewById(R.id.song);
        albumLayout = findViewById(R.id.album_layout);
        songLayout = findViewById(R.id.song_layout);
        search = findViewById(R.id.search);
        searchBusy = findViewById(R.id.search_busy);
        engineStatus = findViewById(R.id.engine_status);
        searchCancel = findViewById(R.id.search_cancel);
        error = findViewById(R.id.error);
        resultContainer = findViewById(R.id.result_container);
        previewImage = findViewById(R.id.preview_image);
        previewText = findViewById(R.id.preview_text);
        resultNavigation = findViewById(R.id.result_navigation);
        download = findViewById(R.id.download);
        progressContainer = findViewById(R.id.progress_container);
        downloadBusy = findViewById(R.id.download_busy);
        progress = findViewById(R.id.progress);
        progressPercent = findViewById(R.id.progress_percent);
        progressCount = findViewById(R.id.progress_count);
        trackName = findViewById(R.id.track_name);
        trackErrors = findViewById(R.id.track_errors);
        openMusic = findViewById(R.id.open_music);
    }

    /** Shows and enables the sections that belong to the current phase, like muzlib-desktop. */
    private void render() {
        boolean setup = phase == Phase.SETUP;
        boolean editable = setup && !searching;
        audioFormatView.setEnabled(editable);
        for (int id : new int[]{R.id.type_artist, R.id.type_album, R.id.type_song}) {
            findViewById(id).setEnabled(editable);
        }
        artist.setEnabled(editable);
        album.setEnabled(editable);
        song.setEnabled(editable);

        search.setEnabled(engineReady && !searching && (setup || phase == Phase.DONE));
        searchBusy.setVisibility(searching ? View.VISIBLE : View.GONE);
        searchCancel.setVisibility(searching ? View.VISIBLE : View.GONE);

        resultContainer.setVisibility(setup ? View.GONE : View.VISIBLE);
        resultNavigation.setVisibility(phase == Phase.RESULTS && results.size() > 1 ? View.VISIBLE : View.GONE);
        download.setEnabled(phase == Phase.RESULTS);

        boolean downloading = phase == Phase.DOWNLOADING;
        progressContainer.setVisibility(downloading || phase == Phase.DONE ? View.VISIBLE : View.GONE);
        downloadBusy.setVisibility(downloading ? View.VISIBLE : View.INVISIBLE);
        openMusic.setVisibility(phase == Phase.DONE && lastDownloaded != null ? View.VISIBLE : View.GONE);
    }

    private void emphasizeCheckedType() {
        for (int id : new int[]{R.id.type_artist, R.id.type_album, R.id.type_song}) {
            MaterialRadioButton button = findViewById(id);
            button.setTypeface(null, button.isChecked() ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        }
    }

    private SearchType selectedType() {
        int checked = searchType.getCheckedRadioButtonId();
        if (checked == R.id.type_album) {
            return SearchType.ALBUM;
        }
        if (checked == R.id.type_song) {
            return SearchType.SONG;
        }
        return SearchType.ARTIST;
    }

    private void onSearch() {
        SearchType type = selectedType();
        String artistName = artist.getText().toString().trim();
        String title = (type == SearchType.ALBUM ? album : song).getText().toString().trim();
        int op = ++operation;

        // A new search starts over, as in muzlib-desktop
        phase = Phase.SETUP;
        searching = true;
        results.clear();
        error.setVisibility(View.GONE);
        render();

        worker.execute(() -> {
            try {
                List<SearchResult> found = downloader.search(type, artistName, title);
                ui(() -> {
                    if (op != operation) {
                        return;
                    }
                    searching = false;
                    if (found.isEmpty()) {
                        showError(getString(R.string.no_results));
                    } else {
                        results.addAll(found);
                        phase = Phase.RESULTS;
                        showResult(0);
                    }
                    render();
                });
            } catch (MuzlibException e) {
                ui(() -> {
                    if (op == operation) {
                        searching = false;
                        showError(e.getMessage());
                        render();
                    }
                });
            }
        });
    }

    /** Shows result {@code index} (wrapping around) with its picture and details. */
    private void showResult(int index) {
        if (results.isEmpty()) {
            return;
        }
        resultIndex = Math.floorMod(index, results.size());
        SearchResult result = results.get(resultIndex);
        previewText.setText(Html.fromHtml(describe(result), Html.FROM_HTML_MODE_COMPACT));
        previewImage.setImageDrawable(null);
        String url = result.thumbnailUrl();
        thumbnails.load(url, bitmap -> {
            // Ignore images that arrive after the user moved on to another result
            if (resultIndex < results.size() && url.equals(results.get(resultIndex).thumbnailUrl())) {
                previewImage.setImageBitmap(bitmap);
            }
        });
        if (results.size() > 1) {
            engineStatus.setText(getString(R.string.result_position, resultIndex + 1, results.size()));
        }
    }

    /** The preview text, with the same fields muzlib-desktop shows. */
    private String describe(SearchResult result) {
        String artistLabel = result.artists().contains(", ") ? getString(R.string.label_artists)
                : getString(R.string.label_artist);
        StringBuilder html = new StringBuilder();
        if (result.type() == SearchType.SONG) {
            line(html, getString(R.string.label_title), result.name());
        }
        line(html, artistLabel, result.artists());
        if (result.type() == SearchType.ALBUM) {
            line(html, getString(R.string.label_album), result.name());
        } else if (result.type() == SearchType.SONG) {
            line(html, getString(R.string.label_album), result.album());
        }
        return html.toString();
    }

    private static void line(StringBuilder html, String label, String value) {
        if (html.length() > 0) {
            html.append("<br>");
        }
        html.append("<b>").append(TextUtils.htmlEncode(label)).append("</b> ").append(TextUtils.htmlEncode(value));
    }

    private void onDownload() {
        SearchResult selected = results.get(resultIndex);
        AudioFormat format = audioFormat;
        int op = ++operation;

        phase = Phase.DOWNLOADING;
        lastDownloaded = null;
        engineStatus.setText("");
        progress.setProgressCompat(0, false);
        progressPercent.setText(getString(R.string.percent, 0));
        progressCount.setText(getString(R.string.count, 0, 0));
        trackName.setText(R.string.retrieving);
        trackErrors.setText("");
        trackErrors.setVisibility(View.GONE);
        render();

        worker.execute(() -> {
            try {
                DownloadSummary summary = downloader.download(selected, format, new ScreenListener(op));
                ui(() -> {
                    if (op != operation) {
                        return;
                    }
                    phase = Phase.DONE;
                    trackName.setText(summary.failed() == 0 ? getString(R.string.done)
                            : getString(R.string.done_with_failures, summary.failed()));
                    render();
                });
            } catch (MuzlibException e) {
                ui(() -> {
                    if (op == operation) {
                        phase = Phase.DONE;
                        trackName.setText("");
                        showError(e.getMessage());
                        render();
                    }
                });
            }
        });
    }

    /** Updates the progress section; called on the worker thread. */
    private final class ScreenListener implements DownloadListener {
        private final int op;
        // Only touched on the main thread
        private int total;
        private int completed;

        ScreenListener(int op) {
            this.op = op;
        }

        @Override
        public boolean isCancelled() {
            return op != operation;
        }

        @Override
        public void onTrackStarted(String title, int index, int total) {
            ui(() -> {
                if (op == operation) {
                    this.total = total;
                    // As in muzlib-desktop: the bar counts finished tracks
                    setProgress(completed, total);
                    trackName.setText(title);
                }
            });
        }

        @Override
        public void onProgress(Stage stage, long downloadedBytes, long totalBytes) {
        }

        @Override
        public void onTrackDownloaded(String title, String path) {
            ui(() -> {
                if (op == operation) {
                    lastDownloaded = new File(path);
                    advance();
                }
            });
        }

        @Override
        public void onTrackSkipped(String title) {
            ui(() -> {
                if (op == operation) {
                    advance();
                }
            });
        }

        @Override
        public void onTrackFailed(String title, String reason) {
            Log.w(TAG, "Failed: " + title + ": " + reason);
            ui(() -> {
                if (op == operation) {
                    trackErrors.append((trackErrors.length() > 0 ? "\n" : "") + title + ": " + reason);
                    trackErrors.setVisibility(View.VISIBLE);
                    advance();
                }
            });
        }

        private void advance() {
            completed++;
            setProgress(completed, total);
        }
    }

    private void setProgress(int done, int total) {
        int percent = total > 0 ? Math.min(100, done * 100 / total) : 0;
        progress.setProgressCompat(percent, true);
        progressPercent.setText(getString(R.string.percent, percent));
        progressCount.setText(getString(R.string.count, done, Math.max(total, done)));
    }

    /**
     * Back to the start, as in muzlib-desktop. A running search or download can't be
     * interrupted mid-track: its results are ignored and a download stops after the current track.
     */
    private void cancel() {
        operation++;
        searching = false;
        phase = Phase.SETUP;
        results.clear();
        engineStatus.setText("");
        render();
    }

    private void showError(String message) {
        error.setText(message);
        error.setVisibility(View.VISIBLE);
    }

    /** Opens the last downloaded track in a music player (Android has no file manager view of app storage). */
    private void openLastDownloaded() {
        if (lastDownloaded == null) {
            return;
        }
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".files", lastDownloaded);
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "audio/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.open_music)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.no_player, Toast.LENGTH_SHORT).show();
        }
    }

    private void ui(Runnable action) {
        runOnUiThread(action);
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        thumbnails.shutdown();
        super.onDestroy();
    }
}
