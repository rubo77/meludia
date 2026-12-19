package org.screenlite.webkiosk;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.MotionEvent;
import android.webkit.WebView;
import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.WebViewListener;

public class MainActivity extends BridgeActivity {
    private static final int SETTINGS_TAP_COUNT = 5;
    private static final long SETTINGS_TAP_WINDOW_MS = 2_000;

    private int settingsTapCount;
    private long firstSettingsTapAt;
    private int progressRevision = -1;

    @SuppressLint("AddJavascriptInterface")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        bridgeBuilder.addWebViewListener(new WebViewListener() {
            @Override
            public void onPageLoaded(WebView webView) {
                OfflineShim.inject(webView);
                rememberSpiral(webView.getUrl());
            }
        });
        super.onCreate(savedInstanceState);
        CacheProxy.init(this);
        LocalProgress.init(this);
        if (getBridge() != null) {
            getBridge().setWebViewClient(new CachingWebViewClient(getBridge()));
            if (getBridge().getWebView() != null) {
                getBridge().getWebView().addJavascriptInterface(new MeludiaBridge(), "MeludiaNative");
            }
        }
        // The initial load capacitor fires races the client installation
        // above: when it escapes before the CachingWebViewClient is in
        // place, it reaches the real server, which answers unauthenticated
        // with a redirect to the real login page. Forcing a fresh navigation
        // here cancels whatever escaped and deterministically lands on the
        // spiral through the now-active interception.
        WebView startWebView = (getBridge() != null) ? getBridge().getWebView() : null;
        if (startWebView != null) {
            if (!getPreferences(MODE_PRIVATE).getBoolean("cacheEpoch1", false)) {
                // One-time migration: early builds served html pages with a
                // year-long immutable cache header, and a cached copy
                // bypasses interception completely, so it keeps its live
                // logout navigation no matter how the current build patches
                // pages at serve time.
                startWebView.clearCache(true);
                getPreferences(MODE_PRIVATE).edit().putBoolean("cacheEpoch1", true).apply();
            }
            startWebView.loadUrl(MeludiaSettings.DEFAULT_URL);
        }
        EdgeToEdge.enable(this);
        hideSystemUi();

        // Kiosk mode: back never closes the app. From an exercise it returns
        // to the spiral the exercise belongs to, from anywhere else to the
        // spiral visited most recently; on a spiral it does nothing.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                WebView webView = (getBridge() != null) ? getBridge().getWebView() : null;
                if (webView == null) {
                    return;
                }
                String spiral = spiralFor(webView.getUrl());
                if (spiral != null) {
                    webView.loadUrl(spiral);
                }
            }
        });
    }

    /**
     * Resolves which spiral the back button should lead to for the current
     * url: the owning spiral of an exercise, null while already on a spiral
     * (back is a no-op there), or the most recently visited spiral for every
     * other page.
     */
    private String spiralFor(String url) {
        String path = url != null ? Uri.parse(url).getPath() : null;
        if (path == null) {
            return lastSpiralUrl();
        }
        java.util.regex.Matcher exercise = java.util.regex.Pattern
            .compile(".*/game/Exercise/(M\\d+T\\d+)B\\d+E\\d+.*")
            .matcher(path);
        if (exercise.matches()) {
            return "https://web.meludia.com/de/game/Target/" + exercise.group(1);
        }
        if (path.matches(".*/game/Target/M\\d+T\\d+.*")) {
            return null;
        }
        return lastSpiralUrl();
    }

    private String lastSpiralUrl() {
        String path = getPreferences(MODE_PRIVATE).getString("lastSpiralPath", null);
        if (path == null) {
            return MeludiaSettings.DEFAULT_URL;
        }
        return "https://web.meludia.com" + path;
    }

    private void rememberSpiral(String url) {
        if (url == null) {
            return;
        }
        String path = Uri.parse(url).getPath();
        if (path != null && path.matches(".*/game/Target/M\\d+T\\d+.*")) {
            getPreferences(MODE_PRIVATE).edit().putString("lastSpiralPath", path).apply();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        hideSystemUi();

        int revision = LocalProgress.revision();
        if (progressRevision < 0) {
            progressRevision = revision;
        } else if (revision != progressRevision) {
            progressRevision = revision;
            WebView webView = (getBridge() != null) ? getBridge().getWebView() : null;
            if (webView != null) {
                webView.loadUrl(lastSpiralUrl());
            }
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN && isInSettingsCorner(event)) {
            long now = System.currentTimeMillis();
            if (settingsTapCount == 0 || now - firstSettingsTapAt > SETTINGS_TAP_WINDOW_MS) {
                settingsTapCount = 0;
                firstSettingsTapAt = now;
            }

            settingsTapCount++;
            if (settingsTapCount >= SETTINGS_TAP_COUNT) {
                settingsTapCount = 0;
                startActivity(new Intent(this, SettingsActivity.class));
                return true;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            hideSystemUi();
        }
    }

    private boolean isInSettingsCorner(MotionEvent event) {
        float cornerSize = 120 * getResources().getDisplayMetrics().density;
        float height = getWindow().getDecorView().getHeight();
        return event.getX() <= cornerSize && event.getY() >= height - cornerSize;
    }

    private void hideSystemUi() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat controller = new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.hide(WindowInsetsCompat.Type.systemBars());
    }
}
