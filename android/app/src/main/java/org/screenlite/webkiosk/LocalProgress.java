package org.screenlite.webkiosk;

import android.content.Context;
import android.util.Log;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Local replacement for the Meludia server-side account state. Progress is
 * stored as one JSON document in the app-private files directory; nothing
 * ever leaves the device. The store keeps one entry per completed exercise
 * plus the xp/level aggregates the game posts back after each result.
 */
public final class LocalProgress {
    private static final String TAG = "MeludiaProgress";
    private static final String FILE_NAME = "progress.json";

    private static JSONObject state;
    private static File stateFile;

    private LocalProgress() {}

    public static synchronized void init(Context context) {
        stateFile = new File(context.getFilesDir(), FILE_NAME);
        load();
    }

    private static void load() {
        state = null;
        if (stateFile != null && stateFile.isFile()) {
            try {
                FileInputStream in = new FileInputStream(stateFile);
                byte[] buf = new byte[(int) stateFile.length()];
                int read = 0;
                while (read < buf.length) {
                    int n = in.read(buf, read, buf.length - read);
                    if (n < 0) {
                        break;
                    }
                    read += n;
                }
                in.close();
                state = new JSONObject(new String(buf, 0, read, StandardCharsets.UTF_8));
            } catch (IOException | JSONException e) {
                Log.w(TAG, "progress file unreadable, starting fresh: " + e);
                state = null;
            }
        }
        if (state == null) {
            state = freshState();
        }
    }

    private static JSONObject freshState() {
        JSONObject fresh = new JSONObject();
        try {
            fresh.put("exercises", new JSONObject());
            fresh.put("xp", 0);
            fresh.put("level", 1);
            fresh.put("tutoStatus", 2);
            fresh.put("revision", 0);
        } catch (JSONException ignored) {
        }
        return fresh;
    }

    private static synchronized void persist() {
        if (stateFile == null) {
            return;
        }
        try {
            FileOutputStream out = new FileOutputStream(stateFile);
            out.write(state.toString().getBytes(StandardCharsets.UTF_8));
            out.close();
        } catch (IOException e) {
            Log.e(TAG, "progress persist failed: " + e);
        }
    }

    /**
     * Records one finished exercise. Stars count as progression only when
     * they improve on the stored best; replays with fewer stars keep the
     * earlier result.
     */
    public static synchronized void recordResult(String exerciseId, int stars, int xp, int level) {
        try {
            JSONObject exercises = state.getJSONObject("exercises");
            JSONObject existing = exercises.optJSONObject(exerciseId);
            int previousStars = existing != null ? existing.optInt("stars", 0) : -1;
            if (stars > previousStars) {
                JSONObject entry = new JSONObject();
                entry.put("stars", stars);
                entry.put("status", 2);
                exercises.put(exerciseId, entry);
            }
            if (xp >= 0) {
                state.put("xp", xp);
            }
            if (level > 0) {
                state.put("level", level);
            }
            persist();
            Log.d(TAG, "recorded " + exerciseId + " stars=" + stars);
        } catch (JSONException e) {
            Log.e(TAG, "recordResult failed: " + e);
        }
    }

    public static synchronized void recordTutoStatus(int tutoStatus) {
        try {
            state.put("tutoStatus", tutoStatus);
            persist();
        } catch (JSONException ignored) {
        }
    }

    public static synchronized int countCompleted() {
        JSONObject exercises = state.optJSONObject("exercises");
        return exercises != null ? exercises.length() : 0;
    }

    /**
     * Wipes all progress; the next status synthesis answers with the fresh
     * initial state where only the first exercise of each branch is open.
     */
    public static synchronized void reset() {
        int revision = state.optInt("revision", 0) + 1;
        state = freshState();
        try {
            state.put("revision", revision);
        } catch (JSONException ignored) {
        }
        persist();
        Log.d(TAG, "progress reset");
    }

    public static synchronized int revision() {
        return state.optInt("revision", 0);
    }

    /**
     * Builds the JSON document the game expects from GET <locale>/game/module/.
     * The locking logic in the spiral reads only this document, so the whole
     * progression system runs locally from it.
     */
    public static synchronized String moduleStatusJson() {
        try {
            JSONObject out = new JSONObject();
            out.put("errorReviewTickets", 5);
            org.json.JSONArray arr = new org.json.JSONArray();
            JSONObject exercises = state.getJSONObject("exercises");
            List<String> ids = new ArrayList<>();
            java.util.Iterator<String> it = exercises.keys();
            while (it.hasNext()) {
                ids.add(it.next());
            }
            ids.sort(Comparator.naturalOrder());
            for (String id : ids) {
                JSONObject entry = exercises.getJSONObject(id);
                JSONObject row = new JSONObject();
                row.put("exercise", id);
                row.put("stars", String.valueOf(entry.optInt("stars", 0)));
                row.put("status", String.valueOf(entry.optInt("status", 2)));
                arr.put(row);
            }
            out.put("exerciseStatus", arr);
            out.put("isPremium", 0);
            out.put("level", state.optInt("level", 1));
            out.put("levelTest", "discovery");
            JSONObject social = new JSONObject();
            social.put("hasReplied", false);
            social.put("hasLiked", false);
            social.put("hasShared", false);
            social.put("microPayment", false);
            out.put("social", social);
            out.put("tutoStatus", state.optInt("tutoStatus", 2));
            out.put("xp", String.valueOf(state.optInt("xp", 0)));
            out.put("xpNextlevel", 15.6875);
            return out.toString();
        } catch (JSONException e) {
            Log.e(TAG, "moduleStatusJson failed: " + e);
            return "{}";
        }
    }
}
