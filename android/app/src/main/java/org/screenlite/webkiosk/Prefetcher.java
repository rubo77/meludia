package org.screenlite.webkiosk;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.webkit.WebView;
import org.json.JSONObject;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * Preloads all exercises of the M1T1 target tree in the background so they
 * are available offline. A hidden WebView loads each exercise page for real,
 * so every resource the game engine requests (audio, playlists, sprites)
 * passes through the CachingWebViewClient into the persistent cache.
 */
public final class Prefetcher {
    private static final String TAG = "MeludiaPrefetch";
    private static final String PREFS = "meludia_prefetch";
    private static final String KEY_DONE = "done_exercises";
    private static final String KEY_FINISHED = "finished";
    private static final String EXERCISES_JSON = "https://web.meludia.com/assets/js/jsons/exercises.de.json";
    private static final String EXERCISE_URL = "https://web.meludia.com/de/game/Exercise/";
    private static final int MIN_DWELL_MS = 5_000;
    private static final int MAX_DWELL_MS = 45_000;
    private static final int IDLE_REQUIRED_MS = 4_000;

    private static Prefetcher instance;

    private final Context appContext;
    private Thread thread;
    private volatile boolean stopRequested;
    private volatile boolean running;
    private volatile int totalCount;
    private volatile int doneThisRun;
    private volatile String currentExercise = "";
    private WebView hiddenWebView;

    private Prefetcher(Context context) {
        appContext = context.getApplicationContext();
    }

    public static synchronized Prefetcher get(Context context) {
        if (instance == null) {
            instance = new Prefetcher(context);
        }
        return instance;
    }

    private SharedPreferences prefs() {
        return appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public boolean isRunning() {
        return running;
    }

    public boolean isFinished() {
        return prefs().getBoolean(KEY_FINISHED, false);
    }

    public String statusText() {
        String done = prefs().getString(KEY_DONE, "");
        int doneCount = done.isEmpty() ? 0 : done.split(",").length;
        if (isFinished()) {
            return "Vorladen abgeschlossen (" + doneCount + " Einheiten)";
        }
        if (running) {
            return "Vorladen laeuft: " + doneCount + (totalCount > 0 ? "/" + totalCount : "") + " Einheiten" + (currentExercise.isEmpty() ? "" : " - " + currentExercise);
        }
        if (doneCount > 0) {
            return "Vorladen pausiert: " + doneCount + " Einheiten fertig";
        }
        return "Noch nichts vorgeladen";
    }

    public void resetProgress() {
        prefs().edit().remove(KEY_DONE).remove(KEY_FINISHED).apply();
    }

    /**
     * Starts the prefetch loop unless already running or finished.
     * Must be called once the game page is reachable (i.e. the user is logged in).
     */
    public synchronized void maybeStart(Activity activity) {
        if (running || isFinished()) {
            return;
        }
        if (!isOnline()) {
            Log.d(TAG, "offline, not starting prefetch");
            return;
        }
        stopRequested = false;
        running = true;
        final WeakReference<Activity> activityRef = new WeakReference<>(activity);
        thread = new Thread(() -> runLoop(activityRef), "meludia-prefetch");
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    public synchronized void stop() {
        stopRequested = true;
    }

    private boolean isOnline() {
        ConnectivityManager cm = (ConnectivityManager) appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) {
            return false;
        }
        Network network = cm.getActiveNetwork();
        if (network == null) {
            return false;
        }
        NetworkCapabilities caps = cm.getNetworkCapabilities(network);
        return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    private void runLoop(WeakReference<Activity> activityRef) {
        Log.d(TAG, "prefetch loop started");
        try {
            List<String> exercises = fetchExerciseList();
            if (exercises.isEmpty()) {
                Log.w(TAG, "no exercises discovered, aborting");
                return;
            }
            totalCount = exercises.size();
            Activity activity = activityRef.get();
            if (activity == null) {
                return;
            }
            if (!createHiddenWebView(activity)) {
                return;
            }

            // The entry page must be cached as well, otherwise a cold start
            // has nothing to serve offline.
            Log.d(TAG, "prefetching entry page");
            if (!loadInHiddenWebView(activityRef, MeludiaSettings.DEFAULT_URL)) {
                return;
            }
            dwell();

            for (String code : exercises) {
                if (stopRequested) {
                    Log.d(TAG, "stop requested");
                    return;
                }
                if (!isOnline()) {
                    Log.d(TAG, "network lost, pausing");
                    return;
                }
                if (isDone(code)) {
                    continue;
                }
                if (!awaitHiddenWebView(activityRef)) {
                    return;
                }
                currentExercise = code;
                String url = EXERCISE_URL + code;
                Log.d(TAG, "prefetching " + code);
                if (!loadInHiddenWebView(activityRef, url)) {
                    return;
                }
                dwell();
                markDone(code);
                doneThisRun++;
            }
            if (!stopRequested) {
                prefs().edit().putBoolean(KEY_FINISHED, true).apply();
                Log.d(TAG, "prefetch finished");
            }
        } finally {
            running = false;
            currentExercise = "";
            destroyHiddenWebView(activityRef);
        }
    }

    private List<String> fetchExerciseList() {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(EXERCISES_JSON).openConnection();
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(20_000);
            InputStream in = conn.getInputStream();
            byte[] body = MeludiaCache.readAll(in);
            in.close();
            conn.disconnect();
            JSONObject json = new JSONObject(new String(body, "UTF-8"));
            List<String> result = new ArrayList<>();
            Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (key.matches("M1T1B\\d+E\\d+")) {
                    result.add(key);
                }
            }
            Collections.sort(result);
            Log.d(TAG, "discovered " + result.size() + " exercises");
            return result;
        } catch (Exception e) {
            Log.w(TAG, "exercise list fetch failed: " + e);
            return Collections.emptyList();
        }
    }

    private boolean createHiddenWebView(Activity activity) {
        final boolean[] ok = {false};
        final Object lock = new Object();
        new Handler(Looper.getMainLooper()).post(() -> {
            synchronized (lock) {
                try {
                    hiddenWebView = new WebView(appContext);
                    hiddenWebView.getSettings().setJavaScriptEnabled(true);
                    hiddenWebView.getSettings().setDomStorageEnabled(true);
                    hiddenWebView.setWebViewClient(new android.webkit.WebViewClient() {
                        @Override
                        public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view, android.webkit.WebResourceRequest request) {
                            return CacheProxy.intercept(request);
                        }
                    });
                    ok[0] = true;
                } catch (Exception e) {
                    Log.w(TAG, "hidden webview creation failed: " + e);
                }
                lock.notifyAll();
            }
        });
        synchronized (lock) {
            try {
                lock.wait(5_000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        return ok[0];
    }

    private boolean awaitHiddenWebView(WeakReference<Activity> activityRef) {
        return hiddenWebView != null;
    }

    private boolean loadInHiddenWebView(WeakReference<Activity> activityRef, String url) {
        Activity activity = activityRef.get();
        if (activity == null || hiddenWebView == null) {
            return false;
        }
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                hiddenWebView.loadUrl(url);
            } catch (Exception e) {
                Log.w(TAG, "loadUrl failed: " + e);
            }
        });
        return true;
    }

    /**
     * Waits until the exercise page has settled: a minimum dwell time,
     * then until no proxied requests are in flight for a short while.
     */
    private void dwell() {
        long start = System.currentTimeMillis();
        long idleSince = -1;
        while (System.currentTimeMillis() - start < MAX_DWELL_MS) {
            if (stopRequested) {
                return;
            }
            long elapsed = System.currentTimeMillis() - start;
            if (CacheProxy.inFlightCount() == 0) {
                if (idleSince < 0) {
                    idleSince = System.currentTimeMillis();
                }
                if (elapsed >= MIN_DWELL_MS && System.currentTimeMillis() - idleSince >= IDLE_REQUIRED_MS) {
                    return;
                }
            } else {
                idleSince = -1;
            }
            try {
                Thread.sleep(400);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        Log.d(TAG, "dwell timeout for " + currentExercise);
    }

    private void destroyHiddenWebView(WeakReference<Activity> activityRef) {
        if (hiddenWebView == null) {
            return;
        }
        new Handler(Looper.getMainLooper()).post(() -> {
            try {
                if (hiddenWebView != null) {
                    hiddenWebView.stopLoading();
                    hiddenWebView.destroy();
                }
            } catch (Exception e) {
                Log.w(TAG, "hidden webview destroy failed: " + e);
            }
            hiddenWebView = null;
        });
    }

    private boolean isDone(String code) {
        String done = prefs().getString(KEY_DONE, "");
        for (String entry : done.split(",")) {
            if (entry.equals(code)) {
                return true;
            }
        }
        return false;
    }

    private void markDone(String code) {
        String done = prefs().getString(KEY_DONE, "");
        String updated = done.isEmpty() ? code : done + "," + code;
        prefs().edit().putString(KEY_DONE, updated).apply();
    }
}
