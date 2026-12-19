package org.screenlite.webkiosk;

import android.content.Context;
import android.net.Uri;
import android.webkit.WebResourceResponse;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.util.HashMap;
import java.util.Map;

/**
 * Serves the provisioned offline content tree. The provisioning script copies
 * the complete Meludia content (sound files, playlists, exercise and spiral
 * pages, rules, js/css assets) to the app-external storage directory once per
 * device, mirroring the server URL paths exactly:
 *
 *   https://web.meludia.com/audio/<path>          -> payload/www/audio/<path>
 *   https://web.meludia.com/playlists/<file>      -> payload/www/playlists/<file>
 *   https://web.meludia.com/de/game/Exercise/<id> -> payload/www/de/game/Exercise/<id>
 *
 * Files are streamed straight from disk; nothing is ever fetched over the
 * network.
 */
public final class Payload {
    private static final String ROOT_NAME = "payload/www";

    private Payload() {}

    public static File root(Context context) {
        File external = context.getExternalFilesDir(null);
        if (external == null) {
            return null;
        }
        return new File(external, ROOT_NAME);
    }

    /**
     * Opens the provisioned file for a Meludia URL path, or null when the
     * path is not provisioned. Query strings are stripped and directory
     * traversal is rejected.
     */
    /**
     * Opens the provisioned file for a url path like
     * "/de/game/Exercise/M1T1B1E1". The leading slash is tolerated,
     * directory traversal is rejected.
     */
    public static WebResourceResponse openPath(Context context, String path) {
        File root = root(context);
        if (root == null) {
            return null;
        }
        if (path.contains("..")) {
            return null;
        }
        if (path.startsWith("/")) {
            path = path.substring(1);
        }
        // Files fetched on demand live in the app-private internal storage
        // and shadow the read-only provisioned tree.
        File target = cacheFile(context, "/" + path);
        if (!target.isFile()) {
            target = new File(root, path);
        }
        if (!target.isFile()) {
            return null;
        }
        try {
            String mime = mimeFor(path);
            Map<String, String> headers = new HashMap<>();
            headers.put("Access-Control-Allow-Origin", "*");
            if ("text/html".equals(mime)) {
                // Html must never be cached: the patches below are applied at
                // serve time, and a cached copy would bypass interception
                // entirely and keep its live logout navigation forever.
                headers.put("Cache-Control", "no-store");
                return new WebResourceResponse(mime, encodingFor(path), 200, "OK", headers,
                    new java.io.ByteArrayInputStream(patchServedHtml(target)));
            }
            headers.put("Cache-Control", "max-age=31536000, immutable");
            FileInputStream in = new FileInputStream(target);
            return new WebResourceResponse(mime, encodingFor(path), 200, "OK", headers, in);
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    /**
     * Reads an html page and neutralizes every logout navigation the frozen
     * pages carry. Two variants exist in every page: the inactivity timer
     * sends the browser to /de/logout after twenty minutes without mouse or
     * keyboard events (and touch input never resets it), and the logout
     * button of the page menu calls a logOut() function doing the same.
     * Stretching the timer delay is not an option, because setTimeout
     * overflows to an immediate fire beyond 2^31-1 ms, so the navigation
     * statements themselves become no-ops. The kiosk has no login at all,
     * so nothing may ever navigate there. The bytes are patched at serve
     * time, the payload files on disk stay pristine.
     */
    private static byte[] patchServedHtml(File file) {
        try {
            byte[] raw = java.nio.file.Files.readAllBytes(file.toPath());
            String html = new String(raw, java.nio.charset.StandardCharsets.UTF_8);
            html = html.replace(
                "window.location.href = \"/de/logout\"",
                "void 0"
            );
            html = html.replace(
                "window.location = \"/de/logout\"",
                "void 0"
            );
            return html.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            return new byte[0];
        }
    }

    public static boolean exists(Context context, String relativePath) {
        File root = root(context);
        return root != null && new File(root, relativePath).isFile();
    }

    /**
     * Opens a provisioned asset of a foreign host (cdnjs, google fonts, ...)
     * mirrored below payload/ext/<host>/<path>. Returns null when the file is
     * not provisioned.
     */
    public static WebResourceResponse openForeign(Context context, Uri uri) {
        File root = root(context);
        if (root == null) {
            return null;
        }
        File extRoot = new File(root.getParentFile(), "ext");
        String path = uri.getPath() != null ? uri.getPath() : "";
        if (path.contains("..")) {
            return null;
        }
        if (path.startsWith("/")) {
            path = path.substring(1);
        }
        File target = new File(new File(extRoot, uri.getHost().toLowerCase()), path);
        if (!target.isFile()) {
            return null;
        }
        try {
            String mime = mimeFor(path);
            Map<String, String> headers = new HashMap<>();
            headers.put("Access-Control-Allow-Origin", "*");
            if ("text/html".equals(mime)) {
                // Html must never be cached: the patches below are applied at
                // serve time, and a cached copy would bypass interception
                // entirely and keep its live logout navigation forever.
                headers.put("Cache-Control", "no-store");
                return new WebResourceResponse(mime, encodingFor(path), 200, "OK", headers,
                    new java.io.ByteArrayInputStream(patchServedHtml(target)));
            }
            headers.put("Cache-Control", "max-age=31536000, immutable");
            FileInputStream in = new FileInputStream(target);
            return new WebResourceResponse(mime, encodingFor(path), 200, "OK", headers, in);
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    /**
     * Cache file for on-demand fetched content inside the app-private
     * internal storage. The provisioned payload tree is pushed over adb
     * and owned by the shell user, so the app cannot write into it; the
     * internal storage belongs to the app.
     */
    public static File cacheFile(Context context, String path) {
        String relative = path.startsWith("/") ? path.substring(1) : path;
        return new File(new File(context.getFilesDir(), "upstream-cache"), relative);
    }

    /**
     * Counts provisioned files below one subtree ("audio", "playlists", ...)
     * for the settings status display.
     */
    public static int countBelow(Context context, String subtree) {
        File root = root(context);
        if (root == null) {
            return 0;
        }
        return countRecursive(new File(root, subtree));
    }

    private static int countRecursive(File file) {
        if (!file.exists()) {
            return 0;
        }
        if (file.isFile()) {
            return 1;
        }
        int total = 0;
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                total += countRecursive(child);
            }
        }
        return total;
    }

    static String mimeFor(String path) {
        String lower = path.toLowerCase();
        if (lower.endsWith(".mp3")) {
            return "audio/mpeg";
        }
        if (lower.endsWith(".json")) {
            return "application/json";
        }
        if (lower.endsWith(".js")) {
            return "application/javascript";
        }
        if (lower.endsWith(".css")) {
            return "text/css";
        }
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".svg")) {
            return "image/svg+xml";
        }
        if (lower.endsWith(".gif")) {
            return "image/gif";
        }
        if (lower.endsWith(".webp")) {
            return "image/webp";
        }
        if (lower.endsWith(".woff2")) {
            return "font/woff2";
        }
        if (lower.endsWith(".woff")) {
            return "font/woff";
        }
        if (lower.endsWith(".ttf")) {
            return "font/ttf";
        }
        int lastSegment = lower.lastIndexOf('/');
        String name = lastSegment >= 0 ? lower.substring(lastSegment + 1) : lower;
        if (name.equals("rule")) {
            // Exercise rule endpoints are extensionless json documents.
            return "application/json";
        }
        if (!name.contains(".")) {
            // Extensionless payload files are the server-rendered html pages
            // (spiral and exercise shells).
            return "text/html";
        }
        return "application/octet-stream";
    }

    static String encodingFor(String path) {
        String mime = mimeFor(path);
        return mime.startsWith("text/") || mime.equals("application/json") || mime.equals("application/javascript")
            ? "utf-8"
            : null;
    }
}
