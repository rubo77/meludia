package org.screenlite.webkiosk;

import android.content.Context;
import android.content.res.AssetManager;
import android.webkit.WebResourceResponse;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * Serves the bundled, immutable M1T1 exercise sounds straight from the app
 * assets. The sound files are content-complete and never change, so they are
 * shipped inside the APK under assets/soundfiles/ and served before any
 * disk cache or network lookup. The asset tree mirrors the server paths:
 * https://web.meludia.com/audio/<path> maps to soundfiles/<path>.
 */
public final class Soundfiles {
    private static final String AUDIO_PREFIX = "/audio/";
    private static final String ASSET_ROOT = "soundfiles";

    private Soundfiles() {}

    /**
     * Returns the asset-relative soundfiles path for a Meludia audio URL,
     * or null when the URL is not an audio file path.
     */
    static String assetPathFor(String url) {
        int schemeEnd = url.indexOf("://");
        if (schemeEnd < 0) {
            return null;
        }
        int pathStart = url.indexOf('/', schemeEnd + 3);
        if (pathStart < 0) {
            return null;
        }
        String path = url.substring(pathStart);
        int queryAt = path.indexOf('?');
        if (queryAt >= 0) {
            path = path.substring(0, queryAt);
        }
        if (!path.startsWith(AUDIO_PREFIX)) {
            return null;
        }
        return ASSET_ROOT + "/" + path.substring(AUDIO_PREFIX.length());
    }

    /**
     * Opens the bundled sound as a WebResourceResponse, or null when the
     * asset does not exist.
     */
    public static WebResourceResponse open(Context context, String url) {
        String assetPath = assetPathFor(url);
        if (assetPath == null || context == null) {
            return null;
        }
        try {
            AssetManager assets = context.getAssets();
            InputStream in = assets.open(assetPath);
            Map<String, String> headers = new HashMap<>();
            headers.put("Access-Control-Allow-Origin", "*");
            headers.put("Cache-Control", "max-age=31536000, immutable");
            return new WebResourceResponse("audio/mpeg", null, 200, "OK", headers, in);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Counts how many sound files are bundled, for the settings status line.
     */
    public static int count(Context context) {
        return countRecursive(context.getAssets(), ASSET_ROOT);
    }

    private static int countRecursive(AssetManager assets, String path) {
        try {
            String[] entries = assets.list(path);
            if (entries == null || entries.length == 0) {
                return 1;
            }
            int total = 0;
            for (String entry : entries) {
                total += countRecursive(assets, path + "/" + entry);
            }
            return total;
        } catch (IOException e) {
            return 0;
        }
    }
}
