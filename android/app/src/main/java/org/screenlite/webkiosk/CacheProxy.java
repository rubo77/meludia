package org.screenlite.webkiosk;

import android.content.Context;
import android.net.Uri;
import android.util.Log;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPInputStream;

/**
 * Caching HTTP proxy core shared by the real and the hidden prefetch WebView.
 * Same-host GET requests are proxied network-first and written into the
 * persistent MeludiaCache; when the network fails the cached copy is served.
 * Static assets are served cache-first on every host.
 */
public final class CacheProxy {
    private static final String TAG = "MeludiaCacheProxy";
    private static final String GAME_HOST = "web.meludia.com";
    private static final int CONNECT_TIMEOUT_MS = 15_000;
    private static final int READ_TIMEOUT_MS = 20_000;

    private static final AtomicInteger inFlight = new AtomicInteger(0);
    private static MeludiaCache cache;
    private static Context appContext;

    private CacheProxy() {}

    public static synchronized void init(Context context) {
        appContext = context.getApplicationContext();
        if (cache == null) {
            cache = new MeludiaCache(appContext);
        }
    }

    private static boolean isOffline() {
        if (appContext == null) {
            return false;
        }
        android.net.ConnectivityManager cm = (android.net.ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) {
            return true;
        }
        android.net.Network network = cm.getActiveNetwork();
        if (network == null) {
            return true;
        }
        android.net.NetworkCapabilities caps = cm.getNetworkCapabilities(network);
        return caps == null || !caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    public static MeludiaCache cache() {
        return cache;
    }

    public static int inFlightCount() {
        return inFlight.get();
    }

    /**
     * Handles one request. Returns null when the WebView should load it normally.
     */
    public static WebResourceResponse intercept(WebResourceRequest request) {
        if (cache == null || !"GET".equalsIgnoreCase(request.getMethod())) {
            return null;
        }
        Uri uri = request.getUrl();
        if (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme())) {
            return null;
        }
        String url = uri.toString();
        boolean sameHost = GAME_HOST.equalsIgnoreCase(uri.getHost());
        boolean staticAsset = isStaticAsset(url);
        if (!sameHost && !staticAsset) {
            return null;
        }

        // Bundled immutable exercise sounds always win, online or offline.
        if (sameHost) {
            WebResourceResponse bundled = Soundfiles.open(appContext, url);
            if (bundled != null) {
                return bundled;
            }
        }

        Map<String, String> requestHeaders = request.getRequestHeaders();
        if (requestHeaders != null) {
            for (String name : requestHeaders.keySet()) {
                if (name != null && name.equalsIgnoreCase("Range")) {
                    return null;
                }
            }
        }

        if (staticAsset) {
            WebResourceResponse cached = cache.get(url);
            if (cached != null) {
                return cached;
            }
        }

        if (isOffline()) {
            WebResourceResponse cached = cache.get(url);
            if (cached != null) {
                Log.d(TAG, "offline, serving from cache: " + url);
                return cached;
            }
            return null;
        }

        try {
            return fetchProxyCache(url, requestHeaders);
        } catch (Exception e) {
            Log.d(TAG, "network failed for " + url + ": " + e);
            WebResourceResponse cached = cache.get(url);
            if (cached != null) {
                Log.d(TAG, "serving from cache: " + url);
                return cached;
            }
            return null;
        }
    }

    private static WebResourceResponse fetchProxyCache(String url, Map<String, String> requestHeaders) throws IOException {
        inFlight.incrementAndGet();
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("Accept-Encoding", "identity");
            if (requestHeaders != null) {
                copyHeader(requestHeaders, conn, "Cookie");
                copyHeader(requestHeaders, conn, "User-Agent");
                copyHeader(requestHeaders, conn, "Accept-Language");
            }

            int status = conn.getResponseCode();
            String reason = conn.getResponseMessage() != null ? conn.getResponseMessage() : "";
            String contentType = conn.getContentType();
            String contentEncoding = conn.getContentEncoding();
            Map<String, String> responseHeaders = new HashMap<>();
            for (Map.Entry<String, List<String>> entry : conn.getHeaderFields().entrySet()) {
                String name = entry.getKey();
                if (name == null || entry.getValue().isEmpty()) {
                    continue;
                }
                String lower = name.toLowerCase();
                if (lower.equals("transfer-encoding") || lower.equals("content-encoding") || lower.equals("content-length") || lower.equals("connection")) {
                    continue;
                }
                responseHeaders.put(name, entry.getValue().get(0));
            }

            if (status >= 300 && status < 400) {
                // WebResourceResponse cannot represent redirect status codes.
                // Returning null makes the WebView repeat the request natively
                // and follow the redirect itself.
                conn.disconnect();
                return null;
            }

            InputStream in = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (in == null) {
                conn.disconnect();
                return null;
            }
            byte[] body;
            if ("gzip".equalsIgnoreCase(contentEncoding)) {
                body = MeludiaCache.readAll(new GZIPInputStream(in));
            } else {
                body = MeludiaCache.readAll(in);
            }
            in.close();
            conn.disconnect();

            if (status == 200) {
                cache.put(url, contentType, body);
            }

            String mime = "application/octet-stream";
            String encoding = null;
            if (contentType != null) {
                mime = contentType.split(";")[0].trim();
                for (String part : contentType.split(";")) {
                    part = part.trim();
                    if (part.toLowerCase().startsWith("charset=")) {
                        encoding = part.substring("charset=".length()).trim();
                    }
                }
            }
            return new WebResourceResponse(mime, encoding, status, reason, responseHeaders, new ByteArrayInputStream(body));
        } finally {
            inFlight.decrementAndGet();
        }
    }

    private static void copyHeader(Map<String, String> headers, HttpURLConnection conn, String name) {
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name) && entry.getValue() != null) {
                conn.setRequestProperty(name, entry.getValue());
                return;
            }
        }
    }

    static boolean isStaticAsset(String url) {
        String path = url.split("[?#]")[0].toLowerCase();
        return path.endsWith(".js") || path.endsWith(".css") || path.endsWith(".png") || path.endsWith(".jpg")
            || path.endsWith(".jpeg") || path.endsWith(".svg") || path.endsWith(".webp") || path.endsWith(".gif")
            || path.endsWith(".mp3") || path.endsWith(".ogg") || path.endsWith(".wav") || path.endsWith(".m4a")
            || path.endsWith(".woff") || path.endsWith(".woff2") || path.endsWith(".ttf");
    }
}
