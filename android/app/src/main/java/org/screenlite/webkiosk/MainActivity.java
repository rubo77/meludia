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
        EdgeToEdge.enable(this);
        hideSystemUi();

        // Kiosk mode: back never closes the app, it returns to the exercise
        // selection spiral instead.
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                WebView webView = (getBridge() != null) ? getBridge().getWebView() : null;
                if (webView == null) {
                    return;
                }
                if (!isOnStartPage(webView.getUrl())) {
                    webView.loadUrl(MeludiaSettings.DEFAULT_URL);
                }
            }
        });
    }

    private boolean isOnStartPage(String url) {
        if (url == null) {
            return false;
        }
        Uri uri = Uri.parse(url);
        Uri start = Uri.parse(MeludiaSettings.DEFAULT_URL);
        return start.getHost() != null
            && start.getHost().equalsIgnoreCase(uri.getHost())
            && start.getPath() != null
            && start.getPath().equals(uri.getPath());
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
                webView.loadUrl(MeludiaSettings.DEFAULT_URL);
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
