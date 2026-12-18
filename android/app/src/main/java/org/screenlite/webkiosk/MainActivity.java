package org.screenlite.webkiosk;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.MotionEvent;
import android.webkit.CookieManager;
import android.webkit.WebStorage;
import android.webkit.WebView;
import androidx.activity.EdgeToEdge;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import com.getcapacitor.BridgeActivity;
import com.getcapacitor.WebViewListener;
import org.json.JSONObject;

public class MainActivity extends BridgeActivity {
    private static final int SETTINGS_TAP_COUNT = 5;
    private static final long SETTINGS_TAP_WINDOW_MS = 2_000;

    private int settingsTapCount;
    private long firstSettingsTapAt;
    private String settingsSignature = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        bridgeBuilder.addWebViewListener(new WebViewListener() {
            @Override
            public void onPageLoaded(WebView webView) {
                autoFillLogin(webView);
                String url = webView.getUrl();
                if (url != null && url.contains("/game/Target/")) {
                    Prefetcher.get(MainActivity.this).maybeStart(MainActivity.this);
                }
            }
        });
        super.onCreate(savedInstanceState);
        CacheProxy.init(this);
        if (getBridge() != null) {
            getBridge().setWebViewClient(new CachingWebViewClient(getBridge()));
        }
        EdgeToEdge.enable(this);
        hideSystemUi();
        settingsSignature = MeludiaSettings.credentialsSignature(this);
    }

    @Override
    public void onResume() {
        super.onResume();
        hideSystemUi();

        String currentSignature = MeludiaSettings.credentialsSignature(this);
        if (!currentSignature.equals(settingsSignature)) {
            settingsSignature = currentSignature;
            if (getBridge() != null && getBridge().getWebView() != null) {
                WebView webView = getBridge().getWebView();
                WebStorage.getInstance().deleteAllData();
                // The offline cache holds personalized pages of the previous
                // account, so it has to go as well; prefetching restarts
                // automatically once the new login reaches the game page.
                if (CacheProxy.cache() != null) {
                    CacheProxy.cache().clear();
                }
                Prefetcher prefetcher = Prefetcher.get(this);
                prefetcher.stop();
                prefetcher.resetProgress();
                CookieManager cookieManager = CookieManager.getInstance();
                cookieManager.removeAllCookies(ignored -> {
                    cookieManager.flush();
                    webView.loadUrl(MeludiaSettings.DEFAULT_URL);
                });
            }
        }
    }

    @Override
    public void onDestroy() {
        Prefetcher.get(this).stop();
        super.onDestroy();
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

    private void autoFillLogin(WebView webView) {
        String currentUrl = webView.getUrl();
        if (currentUrl == null || !isMeludiaUrl(currentUrl)) {
            return;
        }

        String username = MeludiaSettings.username(this);
        String password = MeludiaSettings.password(this);
        if (username.isEmpty() || password.isEmpty()) {
            return;
        }

        String quotedUsername = JSONObject.quote(username);
        String quotedPassword = JSONObject.quote(password);
        String quotedTarget = JSONObject.quote(MeludiaSettings.DEFAULT_URL);
        String quotedCredentialsHash = JSONObject.quote(String.valueOf((username + "\n" + password).hashCode()));
        String script =
            "(function(){" +
            "var form=document.querySelector('form#login-form');" +
            "var user=document.querySelector('input[name=\"_username\"]');" +
            "var pass=document.querySelector('input[name=\"_password\"]');" +
            "var key='meludiaAutoLoginSubmitted';" +
            "if(!form||!user||!pass){try{window.sessionStorage.removeItem(key);}catch(e){}return;}" +
            "function setValue(input,value){input.value=value;input.dispatchEvent(new Event('input',{bubbles:true}));input.dispatchEvent(new Event('change',{bubbles:true}));}" +
            "setValue(user," + quotedUsername + ");" +
            "setValue(pass," + quotedPassword + ");" +
            "var alreadySubmitted=false;" +
            "try{alreadySubmitted=window.sessionStorage.getItem(key)===" + quotedCredentialsHash + ";}catch(e){}" +
            "var hasLoginError=Array.prototype.some.call(document.querySelectorAll('div[style*=\"color:red\"],div[style*=\"color: red\"]'),function(el){return el.textContent.trim().length>0;});" +
            "if(!hasLoginError&&!alreadySubmitted){" +
            "try{window.sessionStorage.setItem(key," + quotedCredentialsHash + ");}catch(e){}" +
            "var target=form.querySelector('input[name=\"_target_path\"]');" +
            "if(!target){target=document.createElement('input');target.type='hidden';target.name='_target_path';form.appendChild(target);}" +
            "target.value=" + quotedTarget + ";" +
            "if(form.requestSubmit){form.requestSubmit();}else{form.submit();}" +
            "}" +
            "})();";

        webView.evaluateJavascript(script, null);
    }

    private boolean isMeludiaUrl(String url) {
        return "web.meludia.com".equalsIgnoreCase(Uri.parse(url).getHost());
    }
}
