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

    private final android.os.Handler uiHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private android.widget.LinearLayout packageBanner;
    private android.widget.TextView packageBannerText;
    private android.widget.Button packageBannerButton;
    private android.widget.ProgressBar packageBannerProgress;
    private boolean packageBannerDismissed;
    private String downloadingModule;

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
        UpstreamFetcher.setFetchActivityListener(path -> uiHandler.post(this::showPackageBanner));
        buildPackageBanner();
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

    /**
     * Builds the package download banner once and parks it invisible at the
     * bottom of the screen. It appears when the on-demand fetcher hits the
     * network, because that means the user reached content the device does
     * not hold locally: instead of suffering the file by file spinner, the
     * banner offers to download the whole module package with progress.
     */
    private void buildPackageBanner() {
        float density = getResources().getDisplayMetrics().density;
        int pad = (int) (10 * density);
        packageBannerText = new android.widget.TextView(this);
        packageBannerText.setTextColor(0xFFFFFFFF);
        packageBannerText.setTextSize(13);
        packageBannerButton = new android.widget.Button(this);
        packageBannerButton.setTextSize(12);
        android.widget.LinearLayout row = new android.widget.LinearLayout(this);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.addView(packageBannerText, new android.widget.LinearLayout.LayoutParams(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        row.addView(packageBannerButton);
        packageBannerProgress = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        packageBannerProgress.setVisibility(android.view.View.GONE);
        packageBanner = new android.widget.LinearLayout(this);
        packageBanner.setOrientation(android.widget.LinearLayout.VERTICAL);
        packageBanner.setBackgroundColor(0xDD222222);
        packageBanner.setPadding(pad, pad, pad, pad);
        packageBanner.addView(row);
        packageBanner.addView(packageBannerProgress, new android.widget.LinearLayout.LayoutParams(android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        packageBanner.setVisibility(android.view.View.GONE);
        packageBanner.setOnLongClickListener(v -> {
            packageBannerDismissed = true;
            packageBanner.setVisibility(android.view.View.GONE);
            return true;
        });
        android.widget.FrameLayout content = findViewById(android.R.id.content);
        android.widget.FrameLayout.LayoutParams layout = new android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
            android.view.Gravity.BOTTOM
        );
        layout.leftMargin = (int) (130 * density);
        content.addView(packageBanner, layout);
    }

    private void showPackageBanner() {
        if (packageBanner == null) {
            return;
        }
        if (PackageDownloader.isRunning()) {
            packageBanner.setVisibility(android.view.View.VISIBLE);
            return;
        }
        if (packageBannerDismissed) {
            return;
        }
        String module = currentModule();
        if (module == null) {
            return;
        }
        packageBannerText.setText("Inhalte von " + moduleName(module)
            + " fehlen lokal und werden einzeln nachgeladen. Zum Ausblenden lang druecken.");
        packageBannerButton.setText(moduleName(module) + " komplett laden");
        packageBannerButton.setEnabled(true);
        packageBannerButton.setOnClickListener(v -> startPackageDownload(module));
        packageBanner.setVisibility(android.view.View.VISIBLE);
    }

    private void startPackageDownload(String module) {
        if (!PackageDownloader.start(this, module, new PackageDownloader.Listener() {
            @Override
            public void onProgress(int filesDone, int filesTotal, long bytesDone, long bytesTotal) {
                uiHandler.post(() -> updatePackageProgress(module, filesDone, filesTotal, bytesDone, bytesTotal));
            }

            @Override
            public void onComplete(int failures) {
                uiHandler.post(() -> finishPackageBanner(module, failures));
            }

            @Override
            public void onError(String message) {
                uiHandler.post(() -> {
                    packageBannerText.setText("Paketdownload: " + message);
                    packageBannerButton.setEnabled(true);
                });
            }
        })) {
            return;
        }
        downloadingModule = module;
        packageBannerButton.setEnabled(false);
        packageBannerButton.setText("laedt");
        packageBannerProgress.setVisibility(android.view.View.VISIBLE);
        packageBannerProgress.setProgress(0);
        packageBannerText.setText(moduleName(module) + ": Manifest wird geladen");
    }

    private void updatePackageProgress(String module, int filesDone, int filesTotal, long bytesDone, long bytesTotal) {
        if (packageBanner == null || downloadingModule == null) {
            return;
        }
        int percent = bytesTotal > 0 ? (int) (bytesDone * 100 / bytesTotal) : 0;
        packageBannerProgress.setProgress(percent);
        packageBannerText.setText(moduleName(module) + ": " + filesDone + "/" + filesTotal + " Dateien, "
            + (bytesDone / (1024 * 1024)) + "/" + (bytesTotal / (1024 * 1024)) + " MB");
    }

    private void finishPackageBanner(String module, int failures) {
        downloadingModule = null;
        if (packageBanner == null) {
            return;
        }
        String note = failures == 0 ? "" : " (" + failures + " fehlgeschlagen, werden bei Bedarf einzeln nachgeladen)";
        packageBannerText.setText(moduleName(module) + " komplett geladen" + note + ".");
        packageBannerButton.setVisibility(android.view.View.GONE);
        packageBannerProgress.setVisibility(android.view.View.GONE);
        uiHandler.postDelayed(() -> {
            if (packageBanner != null) {
                packageBanner.setVisibility(android.view.View.GONE);
                packageBannerButton.setVisibility(android.view.View.VISIBLE);
            }
        }, 8000);
    }

    private String currentModule() {
        String path = null;
        WebView webView = (getBridge() != null) ? getBridge().getWebView() : null;
        if (webView != null && webView.getUrl() != null) {
            path = Uri.parse(webView.getUrl()).getPath();
        }
        if (path == null) {
            path = getPreferences(MODE_PRIVATE).getString("lastSpiralPath", null);
        }
        if (path == null) {
            return null;
        }
        java.util.regex.Matcher module = java.util.regex.Pattern.compile("M(\\d)").matcher(path);
        return module.find() ? "m" + module.group(1) : null;
    }

    private static String moduleName(String module) {
        switch (module) {
            case "m1": return "Entdecker";
            case "m2": return "Zwischenstufe";
            case "m3": return "Fortgeschritten";
            case "m4": return "Experte";
            default: return module;
        }
    }

    private void hideSystemUi() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat controller = new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView());
        controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        controller.hide(WindowInsetsCompat.Type.systemBars());
    }
}
