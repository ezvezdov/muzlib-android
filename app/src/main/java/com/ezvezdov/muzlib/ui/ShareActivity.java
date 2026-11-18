package com.ezvezdov.muzlib.ui;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

/**
 * Receives text shared from other apps (the share sheet) and hands it to {@link MainActivity}.
 *
 * <p>Sharing straight to MainActivity lost every share after the first: MainActivity runs
 * as a single task, and Android treats a second share like the one that started that task
 * (same action and type; extras don't count) as "bring the task to the front", without
 * passing the new text on. A unique data URI makes each forwarded intent different, so
 * MainActivity always gets it in onNewIntent.
 */
public class ShareActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String text = getIntent().getStringExtra(Intent.EXTRA_TEXT);
        if (text != null && !text.isBlank()) {
            startActivity(new Intent(this, MainActivity.class)
                    .setAction(MainActivity.ACTION_SHARED_TEXT)
                    .setData(Uri.parse("muzlib-share:" + System.nanoTime()))
                    .putExtra(MainActivity.EXTRA_SHARED_TEXT, text)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
        finish();
    }
}
