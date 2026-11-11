package com.ezvezdov.muzlib;

import android.os.Bundle;
import android.util.Log;
import android.widget.TextView;

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    private static final String TAG = "Muzlib";

    private final ExecutorService pythonExecutor = Executors.newSingleThreadExecutor();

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

        TextView status = findViewById(R.id.status);

        // Starting Python and importing yt-dlp takes a while, so keep it off the UI thread.
        pythonExecutor.execute(() -> {
            String result;
            try {
                if (!Python.isStarted()) {
                    Python.start(new AndroidPlatform(getApplicationContext()));
                }
                result = Python.getInstance().getModule("smoke").callAttr("versions").toString();
                Log.i(TAG, "Embedded Python OK:\n" + result);
            } catch (Exception e) {
                Log.e(TAG, "Embedded Python failed", e);
                result = "Python error: " + e.getMessage();
            }
            String text = result;
            runOnUiThread(() -> status.setText(text));
        });
    }

    @Override
    protected void onDestroy() {
        pythonExecutor.shutdownNow();
        super.onDestroy();
    }
}
