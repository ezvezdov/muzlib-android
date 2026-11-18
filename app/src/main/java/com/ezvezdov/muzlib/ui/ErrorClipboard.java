package com.ezvezdov.muzlib.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.widget.Toast;

import com.ezvezdov.muzlib.R;

/** Copies an error message to the clipboard, so it can be pasted into a bug report. */
final class ErrorClipboard {

    private ErrorClipboard() {
    }

    static void copy(Context context, String title, String details) {
        StringBuilder text = new StringBuilder(context.getString(R.string.app_name));
        try {
            text.append(' ').append(context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName);
        } catch (PackageManager.NameNotFoundException ignored) {
            // Our own package always exists
        }
        text.append(" (Android ").append(Build.VERSION.RELEASE).append(")\n").append(title);
        if (details != null && !details.isEmpty()) {
            text.append("\n").append(details);
        }
        ClipboardManager clipboard = context.getSystemService(ClipboardManager.class);
        clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.copy_error_label), text));
        // Android 13+ confirms copies itself; a toast as well would say it twice
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context, R.string.error_copied, Toast.LENGTH_SHORT).show();
        }
    }
}
