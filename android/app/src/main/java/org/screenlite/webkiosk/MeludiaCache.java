package org.screenlite.webkiosk;

import android.content.Context;
import android.webkit.WebResourceResponse;
import org.json.JSONObject;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

/**
 * Persistent disk cache for offline use of the Meludia web game.
 * Each cached response is stored as a body file plus a small JSON meta file,
 * keyed by the SHA-256 of the full URL (including query string).
 */
public final class MeludiaCache {
    private static final String TAG = "MeludiaCache";
    private static final String DIR_NAME = "mcache";

    private final File dir;

    public MeludiaCache(Context context) {
        dir = new File(context.getFilesDir(), DIR_NAME);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
    }

    private static String keyFor(String url) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16));
                hex.append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private File bodyFile(String key) {
        return new File(dir, key + ".bin");
    }

    private File metaFile(String key) {
        return new File(dir, key + ".json");
    }

    public synchronized boolean has(String url) {
        String key = keyFor(url);
        return bodyFile(key).isFile() && metaFile(key).isFile();
    }

    public synchronized void put(String url, String contentType, byte[] body) {
        String key = keyFor(url);
        File tmp = new File(dir, key + ".tmp");
        try {
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(body);
            } finally {
                out.close();
            }
            String mime = contentType;
            String encoding = null;
            if (contentType != null) {
                String[] parts = contentType.split(";");
                mime = parts[0].trim();
                for (int i = 1; i < parts.length; i++) {
                    String part = parts[i].trim();
                    if (part.toLowerCase().startsWith("charset=")) {
                        encoding = part.substring("charset=".length()).trim();
                    }
                }
            }
            if (mime == null || mime.isEmpty()) {
                mime = guessMime(url);
            }
            JSONObject meta = new JSONObject();
            meta.put("url", url);
            meta.put("mime", mime);
            if (encoding != null) {
                meta.put("encoding", encoding);
            }
            meta.put("time", System.currentTimeMillis());
            meta.put("size", body.length);
            FileOutputStream metaOut = new FileOutputStream(metaFile(key));
            try {
                metaOut.write(meta.toString().getBytes(StandardCharsets.UTF_8));
            } finally {
                metaOut.close();
            }
            if (!tmp.renameTo(bodyFile(key))) {
                android.util.Log.w(TAG, "rename failed for " + key);
            }
        } catch (Exception e) {
            android.util.Log.w(TAG, "put failed for " + url + ": " + e);
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    /**
     * Returns a WebResourceResponse streaming the cached body, or null when missing.
     */
    public synchronized WebResourceResponse get(String url) {
        String key = keyFor(url);
        File body = bodyFile(key);
        File metaFile = metaFile(key);
        if (!body.isFile() || !metaFile.isFile()) {
            return null;
        }
        try {
            byte[] metaBytes = readAll(new FileInputStream(metaFile));
            JSONObject meta = new JSONObject(new String(metaBytes, StandardCharsets.UTF_8));
            String mime = meta.optString("mime", guessMime(url));
            String encoding = meta.has("encoding") ? meta.getString("encoding") : null;
            Map<String, String> headers = new HashMap<>();
            headers.put("Access-Control-Allow-Origin", "*");
            return new WebResourceResponse(mime, encoding, 200, "OK", headers, new FileInputStream(body));
        } catch (Exception e) {
            android.util.Log.w(TAG, "get failed for " + url + ": " + e);
            return null;
        }
    }

    public synchronized long totalSize() {
        long total = 0;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.getName().endsWith(".bin")) {
                    total += f.length();
                }
            }
        }
        return total;
    }

    public synchronized int fileCount() {
        int count = 0;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.getName().endsWith(".bin")) {
                    count++;
                }
            }
        }
        return count;
    }

    public synchronized void clear() {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        byte[] chunk = new byte[16384];
        int n;
        while ((n = in.read(chunk)) != -1) {
            buffer.write(chunk, 0, n);
        }
        return buffer.toByteArray();
    }

    private static String guessMime(String url) {
        String path = url.split("[?#]")[0].toLowerCase();
        if (path.endsWith(".html") || path.endsWith("/")) return "text/html";
        if (path.endsWith(".js")) return "application/javascript";
        if (path.endsWith(".css")) return "text/css";
        if (path.endsWith(".json")) return "application/json";
        if (path.endsWith(".png")) return "image/png";
        if (path.endsWith(".jpg") || path.endsWith(".jpeg")) return "image/jpeg";
        if (path.endsWith(".svg")) return "image/svg+xml";
        if (path.endsWith(".webp")) return "image/webp";
        if (path.endsWith(".mp3")) return "audio/mpeg";
        if (path.endsWith(".ogg")) return "audio/ogg";
        if (path.endsWith(".wav")) return "audio/wav";
        if (path.endsWith(".woff2")) return "font/woff2";
        if (path.endsWith(".woff")) return "font/woff";
        if (path.endsWith(".ttf")) return "font/ttf";
        return "application/octet-stream";
    }
}
