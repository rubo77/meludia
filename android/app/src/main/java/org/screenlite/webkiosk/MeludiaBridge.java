package org.screenlite.webkiosk;

import android.util.Log;
import android.webkit.JavascriptInterface;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * JavascriptInterface exposed to the game as window.MeludiaNative. The
 * injected shim routes the result-syncing ajax calls here, because POST
 * bodies are not accessible in shouldInterceptRequest. Everything is stored
 * in the local progress file; the methods return the response shape the
 * game would have received from the server.
 */
public final class MeludiaBridge {
    private static final String TAG = "MeludiaBridge";

    /**
     * Called with the fields of DataHandler.insertResult as a JSON string.
     * Returns the response body the win flow consumes.
     */
    @JavascriptInterface
    public String recordResult(String payloadJson) {
        try {
            JSONObject payload = new JSONObject(payloadJson);
            String exercise = payload.optString("exercise_id", "");
            int stars = (int) Math.round(payload.optDouble("stars", 0));
            int xp = (int) Math.round(payload.optDouble("xp", -1) / 1000.0);
            int level = (int) Math.round(payload.optDouble("level", 0));
            if (!exercise.isEmpty()) {
                LocalProgress.recordResult(exercise, stars, xp, level);
            }
        } catch (JSONException e) {
            Log.e(TAG, "recordResult payload broken: " + e);
        }
        return "{\"badgesEarned\":[],\"diplomeEarned\":false}";
    }

    @JavascriptInterface
    public void recordTutoStatus(int tutoStatus) {
        LocalProgress.recordTutoStatus(tutoStatus);
    }

    @JavascriptInterface
    public void log(String message) {
        Log.d(TAG, "js: " + message);
    }
}
