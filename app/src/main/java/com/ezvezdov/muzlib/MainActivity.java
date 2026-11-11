package com.ezvezdov.muzlib;

import android.os.Bundle;
import android.os.Environment;
import android.util.Log;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Spike console: runs muzlib downloads on the embedded Python runtime, through
 * the muzlib core's API, and shows progress. Not the final architecture.
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "Muzlib";

    /** Receives output lines from Python; called on the Python worker thread. */
    public interface LineSink {
        void onLine(String line);
    }

    private final ExecutorService pythonExecutor = Executors.newSingleThreadExecutor();

    private TextView output;
    private ScrollView scroll;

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

        output = findViewById(R.id.output);
        scroll = findViewById(R.id.scroll);
        EditText args = findViewById(R.id.args);
        Button run = findViewById(R.id.run);

        // App-specific storage needs no permission and is reachable over adb/USB
        File library = new File(getExternalFilesDir(Environment.DIRECTORY_MUSIC), "Muzlib");
        if (args.getText().length() == 0) {
            args.setText("-l \"" + library + "\" -d song --artist \"Ludwig Göransson\""
                    + " --song \"Can You Hear The Music\" --non_interactive");
        }

        LineSink sink = this::appendLine;

        // Starting Python and preparing ffmpeg takes a while, so keep it off the UI thread.
        pythonExecutor.execute(() -> {
            try {
                if (!Python.isStarted()) {
                    Python.start(new AndroidPlatform(getApplicationContext()));
                }
                Python py = Python.getInstance();
                appendLine(py.getModule("smoke").callAttr("versions").toString());
                appendLine(py.getModule("android_env").callAttr("setup",
                        getApplicationInfo().nativeLibraryDir,
                        getFilesDir().getAbsolutePath()).toString());
                runOnUiThread(() -> run.setEnabled(true));
            } catch (Exception e) {
                Log.e(TAG, "Embedded Python failed", e);
                appendLine("Python error: " + e);
            }
        });

        run.setOnClickListener(v -> {
            run.setEnabled(false);
            String cliArgs = args.getText().toString();
            appendLine("\n$ muzlib " + cliArgs);
            pythonExecutor.execute(() -> {
                long start = System.currentTimeMillis();
                int code;
                try {
                    code = Python.getInstance().getModule("console")
                            .callAttr("run", cliArgs, sink).toInt();
                } catch (Exception e) {
                    Log.e(TAG, "muzlib failed", e);
                    appendLine("Python error: " + e);
                    code = -1;
                }
                appendLine("[exit " + code + " after " + (System.currentTimeMillis() - start) / 1000 + " s]");
                runOnUiThread(() -> run.setEnabled(true));
            });
        });
    }

    private void appendLine(String line) {
        Log.i(TAG, line);
        runOnUiThread(() -> {
            output.append(line + "\n");
            scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
        });
    }

    @Override
    protected void onDestroy() {
        pythonExecutor.shutdownNow();
        super.onDestroy();
    }
}
