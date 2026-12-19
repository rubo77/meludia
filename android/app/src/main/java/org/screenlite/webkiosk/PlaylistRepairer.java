package org.screenlite.webkiosk;

import android.content.Context;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Repairs sequence playlists against upstream-broken sound files. A handful
 * of sound files are defective on the meludia server itself (empty or
 * forbidden responses), so they can never be provisioned. The game picks the
 * round index as Math.random() * 100 regardless of playlist length, which
 * rules out dropping rounds; instead a round that references a missing or
 * empty sound is replaced by the nearest intact round, keeping the playlist
 * at exactly 100 entries. Button playlists are left untouched: a silent
 * answer button is still answerable, while substituting its sound would
 * corrupt the answer semantics.
 */
public final class PlaylistRepairer {
    private static final String TAG = "MeludiaOffline";

    // Replicates the client correctUrl replacement order; like javascript
    // string.replace with a string argument only the first occurrence is
    // stripped per prefix, so nested SG paths keep their inner slashes.
    private static final String[] LEGACY = {
        "az607628.vo.msecnd.net/audio/",
        "Files_Audio/",
        "http://",
        "https://",
        "/",
    };

    private static final Map<String, String> repairedCache = new ConcurrentHashMap<>();
    private static final AtomicInteger substitutedRounds = new AtomicInteger();
    private static final AtomicInteger affectedPlaylists = new AtomicInteger();

    private PlaylistRepairer() {}

    /**
     * Returns the repaired playlist body for a /playlists/ url, or null when
     * the file is not provisioned, not a round-list playlist, or has nothing
     * to repair; in the null cases the caller serves the file unchanged.
     */
    public static String repairedBody(Context context, android.net.Uri uri) {
        String path = uri.getPath();
        if (path == null || path.contains("..")) {
            return null;
        }
        if (path.startsWith("/")) {
            path = path.substring(1);
        }
        File root = Payload.root(context);
        if (root == null) {
            return null;
        }
        File file = new File(root, path);
        if (!file.isFile()) {
            return null;
        }
        String key = file.getAbsolutePath();
        String cached = repairedCache.get(key);
        if (cached != null) {
            return cached.isEmpty() ? null : cached;
        }
        String body = repair(context, file);
        repairedCache.put(key, body != null ? body : "");
        return body;
    }

    public static int substitutedRounds() {
        return substitutedRounds.get();
    }

    public static int affectedPlaylists() {
        return affectedPlaylists.get();
    }

    private static String repair(Context context, File file) {
        String raw;
        try {
            raw = readFully(file);
        } catch (IOException e) {
            return null;
        }
        JSONArray rounds;
        try {
            rounds = new JSONArray(raw);
        } catch (JSONException e) {
            // Button playlists are json objects and stay untouched.
            return null;
        }
        boolean[] broken = new boolean[rounds.length()];
        int brokenCount = 0;
        for (int i = 0; i < rounds.length(); i++) {
            broken[i] = referencesMissingSound(context, rounds.optJSONArray(i));
            if (broken[i]) {
                brokenCount++;
            }
        }
        if (brokenCount == 0) {
            return null;
        }
        if (brokenCount == rounds.length()) {
            Log.w(TAG, "[PAYLOAD] playlist has no intact round at all: " + file.getName());
            return null;
        }
        JSONArray out = new JSONArray();
        int substitutedHere = 0;
        for (int i = 0; i < rounds.length(); i++) {
            JSONArray round = rounds.optJSONArray(i);
            if (!broken[i] || round == null) {
                out.put(round == null ? JSONObject.NULL : round);
                continue;
            }
            int substitute = nearestIntact(broken, i);
            JSONArray substituteRound = rounds.optJSONArray(substitute);
            if (substituteRound != null) {
                out.put(substituteRound);
                substitutedHere++;
                Log.d(TAG, "[PAYLOAD] round " + i + " of " + file.getName()
                    + " references upstream-broken sounds, replaced by round " + substitute);
            } else {
                out.put(round);
            }
        }
        if (substitutedHere > 0) {
            substitutedRounds.addAndGet(substitutedHere);
            affectedPlaylists.incrementAndGet();
        }
        return out.toString();
    }

    private static int nearestIntact(boolean[] broken, int index) {
        int n = broken.length;
        for (int step = 1; step < n; step++) {
            int candidate = (index + step) % n;
            if (!broken[candidate]) {
                return candidate;
            }
        }
        return index;
    }

    private static boolean referencesMissingSound(Context context, JSONArray round) {
        if (round == null) {
            return false;
        }
        List<String> paths = new ArrayList<>();
        collectMp3Paths(round, paths);
        for (String path : paths) {
            if (isMissing(context, normalize(path))) {
                return true;
            }
        }
        return false;
    }

    private static void collectMp3Paths(Object node, List<String> out) {
        if (node instanceof JSONObject) {
            JSONObject obj = (JSONObject) node;
            String mp3 = obj.optString("mp3path", null);
            if (mp3 != null) {
                out.add(mp3);
            }
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                Object child = obj.opt(keys.next());
                if (child instanceof JSONObject || child instanceof JSONArray) {
                    collectMp3Paths(child, out);
                }
            }
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                Object child = arr.opt(i);
                if (child instanceof JSONObject || child instanceof JSONArray) {
                    collectMp3Paths(child, out);
                }
            }
        }
    }

    private static String normalize(String mp3path) {
        String p = mp3path;
        for (String prefix : LEGACY) {
            int at = p.indexOf(prefix);
            if (at >= 0) {
                p = p.substring(0, at) + p.substring(at + prefix.length());
            }
        }
        return p;
    }

    private static boolean isMissing(Context context, String normalizedPath) {
        File root = Payload.root(context);
        if (root == null) {
            return false;
        }
        File target = new File(new File(root, "audio"), normalizedPath);
        return !target.isFile() || target.length() == 0;
    }

    private static String readFully(File file) throws IOException {
        FileInputStream in = new FileInputStream(file);
        try {
            byte[] buffer = new byte[(int) file.length()];
            int offset = 0;
            while (offset < buffer.length) {
                int read = in.read(buffer, offset, buffer.length - offset);
                if (read < 0) {
                    break;
                }
                offset += read;
            }
            return new String(buffer, 0, offset, StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }
}
