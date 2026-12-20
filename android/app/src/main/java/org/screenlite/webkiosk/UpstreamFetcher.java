package org.screenlite.webkiosk;

import android.content.Context;
import android.util.Log;
import android.webkit.WebResourceResponse;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * On-demand completion of the payload tree. The complete sound and
 * playlist universe is mirrored on soundsource.z11.de, so a file that
 * has not been provisioned to the device yet is fetched from there
 * once, written into the payload tree and served. From then on it is
 * available offline like everything else. Files that are already
 * provisioned never touch the network.
 */
public final class UpstreamFetcher {
    private static final String TAG = "MeludiaOffline";
    private static final String HOST = "soundsource.z11.de";
    private static final int CONNECT_TIMEOUT_MS = 4000;
    private static final int READ_TIMEOUT_MS = 8000;

    private static final ConcurrentHashMap<String, Object> PATH_LOCKS = new ConcurrentHashMap<>();

    /**
     * Reports real network fetches, so the ui can point out that content
     * is being completed file by file and offer the bulk package download
     * instead. Invoked on the fetching thread.
     */
    public interface FetchActivityListener {
        void onUpstreamFetch(String path);
    }

    private static volatile FetchActivityListener activityListener;

    public static void setFetchActivityListener(FetchActivityListener listener) {
        activityListener = listener;
    }

    private UpstreamFetcher() {}

    /**
     * True for url paths the upstream server serves without a session:
     * sound files and playlists. Everything else (pages, assets) is either
     * fully provisioned in the base package or unreachable without login.
     */
    public static boolean isFetchableContent(String path) {
        return path.startsWith("/audio/") || path.startsWith("/playlists/");
    }

    /**
     * Downloads the upstream file for the path into the payload tree and
     * returns it as a response, or null when the download fails (no
     * network, upstream error). Concurrent requests for the same path
     * share one download.
     */
    public static WebResourceResponse fetchAndStore(Context context, String path) {
        Object lock = PATH_LOCKS.computeIfAbsent(path, k -> new Object());
        synchronized (lock) {
            try {
                return fetchAndStoreLocked(context, path);
            } finally {
                PATH_LOCKS.remove(path, lock);
            }
        }
    }

    private static WebResourceResponse fetchAndStoreLocked(Context context, String path) {
        File target = Payload.cacheFile(context, path);
        if (target.isFile() && target.length() > 0) {
            // A parallel download completed while this request waited.
            return serveCached(path, target);
        }
        byte[] body = download(path);
        if (body == null || body.length == 0) {
            return null;
        }
        try {
            File parent = target.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            File temp = File.createTempFile("upstream", ".part", parent);
            FileOutputStream out = new FileOutputStream(temp);
            out.write(body);
            out.close();
            if (!temp.renameTo(target)) {
                temp.delete();
            }
        } catch (Exception e) {
            Log.d(TAG, "upstream store failed for " + path + ": " + e.getMessage());
        }
        return serveBytes(path, body);
    }

    private static WebResourceResponse serveCached(String path, File file) {
        try {
            Map<String, String> headers = new HashMap<>();
            headers.put("Access-Control-Allow-Origin", "*");
            headers.put("Cache-Control", "max-age=31536000, immutable");
            return new WebResourceResponse(
                Payload.mimeFor(path),
                Payload.encodingFor(path),
                200,
                "OK",
                headers,
                new java.io.FileInputStream(file)
            );
        } catch (java.io.FileNotFoundException e) {
            return null;
        }
    }

    private static WebResourceResponse serveBytes(String path, byte[] body) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Access-Control-Allow-Origin", "*");
        headers.put("Cache-Control", "max-age=31536000, immutable");
        return new WebResourceResponse(
            Payload.mimeFor(path),
            Payload.encodingFor(path),
            200,
            "OK",
            headers,
            new ByteArrayInputStream(body)
        );
    }

    private static byte[] download(String path) {
        FetchActivityListener listener = activityListener;
        if (listener != null) {
            listener.onUpstreamFetch(path);
        }
        HttpURLConnection connection = null;
        try {
            URI uri = new URI("https", null, HOST, -1, path, null, null);
            URL url = new URL(uri.toASCIIString());
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) AppleWebKit/537.36");
            if (connection.getResponseCode() != 200) {
                Log.d(TAG, "upstream " + connection.getResponseCode() + " for " + path);
                return null;
            }
            InputStream in = connection.getInputStream();
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[16384];
            int read;
            while ((read = in.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
            }
            in.close();
            Log.d(TAG, "upstream fetched " + buffer.size() + " bytes for " + path);
            return buffer.toByteArray();
        } catch (Exception e) {
            Log.d(TAG, "upstream fetch failed for " + path + ": " + e.getMessage());
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

}
