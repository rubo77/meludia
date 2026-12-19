package org.screenlite.webkiosk;

import android.content.Context;
import android.net.Uri;
import android.util.Log;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Fully offline request router. The kiosk never talks to the network: every
 * Meludia request is answered either from the provisioned payload tree or
 * synthesized locally (the user status JSON that drives progression). POST
 * requests cannot be intercepted with their body at this layer, so the real
 * result recording happens in the injected javascript shim; the network
 * level answers them with an empty success as a failsafe. Requests to
 * foreign hosts (tracking, analytics, social) get an instant empty answer.
 */
public final class CacheProxy {
    private static final String TAG = "MeludiaOffline";
    private static final String GAME_HOST = "web.meludia.com";

    private static Context appContext;

    private CacheProxy() {}

    public static synchronized void init(Context context) {
        appContext = context.getApplicationContext();
    }

    /**
     * Handles one request. Never returns null for http(s) requests, because
     * null would hand the request back to the network stack.
     */
    public static WebResourceResponse intercept(WebResourceRequest request) {
        Uri uri = request.getUrl();
        String scheme = uri.getScheme();
        if (!"https".equals(scheme) && !"http".equals(scheme)) {
            return null;
        }
        boolean sameHost = GAME_HOST.equalsIgnoreCase(uri.getHost());
        String method = request.getMethod() != null ? request.getMethod().toUpperCase() : "GET";

        String host = uri.getHost() != null ? uri.getHost() : "";
        if (!sameHost && (host.equals("localhost") || host.endsWith(".localhost") || host.equals("127.0.0.1"))) {
            // Capacitor serves its bridge internals from a local host; those
            // requests belong to the capacitor layer, not to the kiosk.
            return null;
        }

        if (!sameHost) {
            if ("GET".equals(method) || "HEAD".equals(method)) {
                WebResourceResponse foreign = Payload.openForeign(appContext, uri);
                if (foreign != null) {
                    return foreign;
                }
            }
            return emptyResponse();
        }

        if (!"GET".equals(method) && !"HEAD".equals(method)) {
            // Failsafe only: result recording runs through the js bridge.
            return jsonResponse("{}");
        }

        String path = uri.getPath() != null ? uri.getPath() : "";

        // The module menu of the game builds target urls as "Target/M" + id +
        // "T1" where id already carries the M prefix, producing paths like
        // /de/game/Target/MM2T1. Serving the canonical file at that address
        // is not enough, because the spiral boot parses its target id from
        // the visible url and renders nothing. WebResourceResponse forbids
        // real 3xx redirects, so the answer is a small page that moves the
        // browser to the canonical address itself.
        if (path.matches(".*/game/Target/MM\\dT\\d.*")) {
            String clean = path.replaceFirst("(/game/Target/)MM", "$1M");
            String query = uri.getEncodedQuery();
            return redirectPage("https://" + GAME_HOST + clean + (query != null ? "?" + query : ""));
        }

        // The frozen pages carry an inactivity timer that sends the browser
        // to /de/logout after twenty minutes without mouse or keyboard
        // events, and touch input never resets it. The kiosk has no login at
        // all, so both addresses go straight back into the game.
        if (path.equals("/de/logout") || path.equals("/de/login")) {
            return redirectPage("https://" + GAME_HOST + "/de/game/Target/M1T1");
        }

        if (path.contains("/game/module")) {
            return jsonResponse(LocalProgress.moduleStatusJson());
        }

        if (path.contains("/game/get-user-info")) {
            return jsonResponse("{\"status\":true,\"is_trial\":false}");
        }

        if (path.startsWith("/playlists/") && path.endsWith(".json")) {
            String repaired = PlaylistRepairer.repairedBody(appContext, uri);
            if (repaired != null) {
                return jsonResponse(repaired);
            }
        }

        WebResourceResponse provisioned = Payload.openPath(appContext, path);
        if (provisioned != null) {
            return provisioned;
        }

        // Content the device has not been provisioned with yet is fetched
        // from the upstream server once and stored into the payload tree;
        // everything already provisioned never touches the network.
        if ("GET".equals(method) && UpstreamFetcher.isFetchableContent(path)) {
            WebResourceResponse fetched = UpstreamFetcher.fetchAndStore(appContext, path);
            if (fetched != null) {
                return fetched;
            }
        }

        Log.d(TAG, "not provisioned: " + path);
        return notFound(path);
    }

    private static WebResourceResponse redirectPage(String location) {
        String body = "<!doctype html><html><head><meta charset=\"utf-8\">"
            + "<script>location.replace(" + jsString(location) + ");</script>"
            + "</head><body></body></html>";
        Map<String, String> headers = new HashMap<>();
        headers.put("Cache-Control", "no-store");
        return new WebResourceResponse(
            "text/html",
            "utf-8",
            200,
            "OK",
            headers,
            new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8))
        );
    }

    private static String jsString(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static WebResourceResponse jsonResponse(String body) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Access-Control-Allow-Origin", "*");
        headers.put("Cache-Control", "no-store");
        return new WebResourceResponse(
            "application/json",
            "utf-8",
            200,
            "OK",
            headers,
            new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8))
        );
    }

    private static WebResourceResponse notFound(String path) {
        Map<String, String> headers = new HashMap<>();
        return new WebResourceResponse(
            "text/plain",
            "utf-8",
            404,
            "Not Found",
            headers,
            new ByteArrayInputStream(("not provisioned: " + path).getBytes(StandardCharsets.UTF_8))
        );
    }

    private static WebResourceResponse emptyResponse() {
        return new WebResourceResponse(
            "text/plain",
            "utf-8",
            200,
            "OK",
            new HashMap<String, String>(),
            new ByteArrayInputStream(new byte[0])
        );
    }
}
