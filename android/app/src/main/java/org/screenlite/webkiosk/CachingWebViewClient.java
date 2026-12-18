package org.screenlite.webkiosk;

import android.util.Log;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import com.getcapacitor.Bridge;
import com.getcapacitor.BridgeWebViewClient;

/**
 * Capacitor WebViewClient that routes Meludia traffic through the CacheProxy
 * first and only falls back to the Capacitor local server for everything the
 * proxy passes on.
 */
public class CachingWebViewClient extends BridgeWebViewClient {
    private static final String TAG = "MeludiaCachingClient";

    public CachingWebViewClient(Bridge bridge) {
        super(bridge);
    }

    @Override
    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
        String url = request.getUrl().toString();
        boolean meludia = url.contains("web.meludia.com");
        WebResourceResponse proxied = CacheProxy.intercept(request);
        if (proxied != null) {
            if (meludia) {
                Log.d(TAG, "proxied: " + url + (request.isForMainFrame() ? " [mainframe]" : ""));
            }
            return proxied;
        }
        if (meludia && request.isForMainFrame()) {
            Log.d(TAG, "passthrough mainframe: " + url);
        }
        return super.shouldInterceptRequest(view, request);
    }
}
