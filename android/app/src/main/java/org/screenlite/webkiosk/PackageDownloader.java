package org.screenlite.webkiosk;

import android.content.Context;
import android.os.StatFs;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bulk download of a whole module package. The module packages mirror
 * which sound files belong to which module as plain manifest files on
 * soundsource.z11.de (one "size<TAB>path" line per file, paths relative
 * to the server root). The downloader fetches the manifest, skips every
 * file already present locally (provisioned or cache) and downloads the
 * missing ones with a few parallel workers into the same upstream-cache
 * the on-demand fetcher uses, so partially completed packages resume
 * naturally and single files already fetched are never downloaded twice.
 */
public final class PackageDownloader {
    private static final String TAG = "MeludiaOffline";
    private static final String HOST = "soundsource.z11.de";
    private static final int WORKERS = 8;
    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int READ_TIMEOUT_MS = 15000;
    private static final long SPACE_MARGIN_BYTES = 300L * 1024 * 1024;

    public interface Listener {
        /** Reports progress on any thread: done/total files, done/total bytes. */
        void onProgress(int filesDone, int filesTotal, long bytesDone, long bytesTotal);
        /** Terminal state: failures counts files that could not be downloaded. */
        void onComplete(int failures);
        /** Fatal error before completion (no manifest, no space, network gone). */
        void onError(String message);
    }

    private static volatile boolean running;
    private static volatile boolean cancelRequested;

    private PackageDownloader() {}

    public static synchronized boolean isRunning() {
        return running;
    }

    public static synchronized void cancel() {
        cancelRequested = true;
    }

    /**
     * Starts the package download for module "m1".."m4" on a background
     * thread. Returns false when a download is already running.
     */
    public static synchronized boolean start(Context context, String module, Listener listener) {
        if (running) {
            return false;
        }
        running = true;
        cancelRequested = false;
        Context app = context.getApplicationContext();
        new Thread(() -> run(app, module, listener), "package-download").start();
        return true;
    }

    private static void run(Context context, String module, Listener listener) {
        try {
            List<String> manifest = downloadText("/manifests/" + module + ".txt");
            if (manifest == null) {
                listener.onError("Manifest nicht ladbar");
                return;
            }
            List<String[]> missing = new ArrayList<>();
            long missingBytes = 0;
            for (String line : manifest) {
                int tab = line.indexOf('\t');
                if (tab <= 0) {
                    continue;
                }
                long size;
                try {
                    size = Long.parseLong(line.substring(0, tab));
                } catch (NumberFormatException e) {
                    continue;
                }
                String rel = line.substring(tab + 1);
                String path = "/" + rel;
                File cached = Payload.cacheFile(context, path);
                if (Payload.exists(context, rel)) {
                    // The provisioned tree is authoritative; a stray cache
                    // copy would shadow it, so it gets removed instead.
                    if (cached.isFile()) {
                        cached.delete();
                    }
                    continue;
                }
                if (cached.isFile() && cached.length() == size) {
                    continue;
                }
                missing.add(new String[]{String.valueOf(size), rel});
                missingBytes += size;
            }
            if (missing.isEmpty()) {
                listener.onProgress(0, 0, 0, 0);
                listener.onComplete(0);
                return;
            }
            long free = new StatFs(context.getFilesDir().getAbsolutePath()).getAvailableBytes();
            if (free < missingBytes + SPACE_MARGIN_BYTES) {
                listener.onError("Speicher reicht nicht: "
                    + (missingBytes / (1024 * 1024)) + " MB noetig, "
                    + (free / (1024 * 1024)) + " MB frei");
                return;
            }
            int total = missing.size();
            long totalBytes = missingBytes;
            AtomicInteger filesDone = new AtomicInteger();
            AtomicLong bytesDone = new AtomicLong();
            AtomicInteger failures = new AtomicInteger();
            ExecutorService pool = Executors.newFixedThreadPool(WORKERS);
            for (String[] entry : missing) {
                pool.submit(() -> {
                    if (cancelRequested) {
                        return;
                    }
                    long size = Long.parseLong(entry[0]);
                    boolean ok = downloadToCache(context, "/" + entry[1], size);
                    if (!ok) {
                        failures.incrementAndGet();
                    }
                    int done = filesDone.incrementAndGet();
                    long bytes = bytesDone.addAndGet(size);
                    listener.onProgress(done, total, bytes, totalBytes);
                });
            }
            pool.shutdown();
            try {
                pool.awaitTermination(6, TimeUnit.HOURS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            listener.onComplete(failures.get());
        } finally {
            synchronized (PackageDownloader.class) {
                running = false;
            }
        }
    }

    /**
     * Downloads one file into the upstream-cache with an atomic rename,
     * the same layout the on-demand fetcher uses. Existing complete files
     * are skipped, so interrupted packages resume cleanly.
     */
    private static boolean downloadToCache(Context context, String path, long expectedSize) {
        File target = Payload.cacheFile(context, path);
        if (target.isFile() && target.length() == expectedSize) {
            return true;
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
                Log.d(TAG, "package " + connection.getResponseCode() + " for " + path);
                return false;
            }
            File parent = target.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            File temp = File.createTempFile("pkg", ".part", parent);
            try (InputStream in = connection.getInputStream();
                 FileOutputStream out = new FileOutputStream(temp)) {
                byte[] chunk = new byte[16384];
                int read;
                while ((read = in.read(chunk)) != -1) {
                    out.write(chunk, 0, read);
                    if (cancelRequested) {
                        out.close();
                        temp.delete();
                        return false;
                    }
                }
            }
            if (!temp.renameTo(target)) {
                temp.delete();
                return false;
            }
            return true;
        } catch (Exception e) {
            Log.d(TAG, "package fetch failed for " + path + ": " + e.getMessage());
            return false;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static List<String> downloadText(String path) {
        HttpURLConnection connection = null;
        try {
            URI uri = new URI("https", null, HOST, -1, path, null, null);
            URL url = new URL(uri.toASCIIString());
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            if (connection.getResponseCode() != 200) {
                return null;
            }
            InputStream in = connection.getInputStream();
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[16384];
            int read;
            while ((read = in.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
            }
            in.close();
            String body = new String(buffer.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
            List<String> lines = new ArrayList<>();
            for (String line : body.split("\n")) {
                if (!line.isEmpty()) {
                    lines.add(line);
                }
            }
            return lines;
        } catch (Exception e) {
            Log.d(TAG, "manifest fetch failed for " + path + ": " + e.getMessage());
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }
}
