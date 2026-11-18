package com.ezvezdov.muzlib.ui;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.ezvezdov.muzlib.R;
import com.ezvezdov.muzlib.core.NetscapeCookies;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

/**
 * Signs in to YouTube Music in an embedded browser and saves that session's cookies.
 * Android apps can't read other browsers' cookies, so this is how the app gets a
 * signed-in session (the same approach as other YouTube Music clients).
 */
public class SignInActivity extends AppCompatActivity {

    private static final String START_URL = "https://accounts.google.com/ServiceLogin"
            + "?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F";
    private static final String COOKIE_URL = "https://music.youtube.com";
    /** Google sessions last long; yt-dlp just needs a date in the future. */
    private static final long COOKIE_LIFETIME_DAYS = 180;

    private WebView web;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_sign_in);

        MaterialToolbar toolbar = findViewById(R.id.sign_in_toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_done) {
                saveCookies();
                return true;
            }
            return false;
        });
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.sign_in_root), (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        LinearProgressIndicator loading = findViewById(R.id.sign_in_progress);
        web = findViewById(R.id.sign_in_web);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        web.setWebViewClient(new WebViewClient());
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int progress) {
                loading.setVisibility(progress < 100 ? View.VISIBLE : View.INVISIBLE);
                loading.setProgressCompat(progress, true);
            }
        });
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (web.canGoBack()) {
                    web.goBack();
                } else {
                    finish();
                }
            }
        });
        if (savedInstanceState == null) {
            web.loadUrl(START_URL);
        } else {
            web.restoreState(savedInstanceState);
        }
    }

    private void saveCookies() {
        CookieManager manager = CookieManager.getInstance();
        manager.flush();
        long expires = System.currentTimeMillis() / 1000 + TimeUnit.DAYS.toSeconds(COOKIE_LIFETIME_DAYS);
        String content = NetscapeCookies.fromCookieHeader(manager.getCookie(COOKIE_URL), "youtube.com", expires);
        if (NetscapeCookies.youtubeCookies(content).isEmpty()) {
            // Still on the Google sign-in page: YouTube hasn't set any cookies yet
            Toast.makeText(this, R.string.sign_in_first, Toast.LENGTH_LONG).show();
        } else if (!NetscapeCookies.isSignedIn(content)) {
            new MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.not_signed_in_title)
                    .setMessage(R.string.not_signed_in_body)
                    .setNegativeButton(R.string.keep_signing_in, null)
                    .setPositiveButton(R.string.save_anyway, (d, w) -> store(content))
                    .show();
        } else {
            store(content);
        }
    }

    private void store(String content) {
        try {
            new CookieStore(this).save(content);
            new Preferences(this).setCookieMode(Preferences.CookieMode.YOURS);
            setResult(RESULT_OK);
            finish();
        } catch (IOException | IllegalArgumentException e) {
            Toast.makeText(this, getString(R.string.cookies_save_failed, e.getMessage()), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        web.saveState(outState);
    }

    @Override
    protected void onDestroy() {
        web.destroy();
        super.onDestroy();
    }
}
