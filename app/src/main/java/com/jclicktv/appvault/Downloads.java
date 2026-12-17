package com.jclicktv.appvault;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Owns the single active APK download. UI and the foreground service observe it; observers are always called on the
 * main thread and at most ~5 times per second, so progress updates never slow the transfer itself.
 */
final class Downloads {

    enum State { CONNECTING, DOWNLOADING, RETRYING, PAUSED, VERIFYING, READY, FAILED, CANCELLED }

    static final class Task {
        Catalog.App app;
        File file;
        volatile State state = State.CONNECTING;
        volatile long done, total = -1;
        volatile double speed;          // bytes / second, smoothed
        volatile boolean resumable;
        volatile String note;           // retry countdown text
        String error;
        HttpDownloader.Failure failure = HttpDownloader.Failure.NONE;
        String validator;
        // From the downloaded archive, for post-install checks
        String archivePackage;
        long archiveVersionCode = -1;

        boolean active() { return state == State.CONNECTING || state == State.DOWNLOADING || state == State.RETRYING || state == State.VERIFYING; }

        long etaSeconds() {
            if (speed < 1 || total <= 0 || done >= total) return -1;
            return (long) Math.ceil((total - done) / speed);
        }
    }

    interface Observer { void onTask(Task t); }

    private static Downloads instance;

    static synchronized Downloads get(Context c) {
        if (instance == null) instance = new Downloads(c.getApplicationContext());
        return instance;
    }

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final CopyOnWriteArrayList<Observer> observers = new CopyOnWriteArrayList<>();
    private final SharedPreferences prefs;
    final File dir;
    private Task task;
    private HttpDownloader downloader;
    private volatile long lastPost;
    volatile boolean uiVisible;

    private Downloads(Context c) {
        ctx = c;
        prefs = c.getSharedPreferences("download", Context.MODE_PRIVATE);
        File ext = c.getExternalFilesDir(null);
        // API 23's package installer only reads file:// URIs, which must be on shared (external) storage.
        File base = (ext != null && (Build.VERSION.SDK_INT < 24 || ext.canWrite())) ? ext : c.getFilesDir();
        dir = new File(base, "apk");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        restore();
    }

    Task current() { return task; }

    void addObserver(Observer o) { observers.addIfAbsent(o); }

    void removeObserver(Observer o) { observers.remove(o); }

    /** Starts (or resumes) a download. Returns the task that now owns the screen. */
    Task start(Catalog.App app) {
        if (task != null && task.app.id.equals(app.id) && task.app.apkUrl.equals(app.apkUrl)) {
            if (task.active() || task.state == State.READY) return task;
            resume();
            return task;
        }
        if (task != null && task.active()) return task;            // one download at a time
        if (task != null) discard(task);
        Task t = new Task();
        t.app = app;
        t.file = new File(dir, "dl-" + safe(app.id) + ".apk");
        t.total = app.size > 0 ? app.size : -1;
        task = t;
        persist();
        launch();
        return t;
    }

    void pause() {
        if (task == null || !task.active() || downloader == null) return;
        downloader.requestPause();
    }

    void resume() {
        if (task == null) return;
        if (task.state == State.PAUSED || task.state == State.FAILED) {
            task.error = null;
            task.failure = HttpDownloader.Failure.NONE;
            launch();
        }
    }

    void cancel() {
        if (task == null) return;
        Task t = task;
        if (t.active() && downloader != null) {
            downloader.requestCancel();      // worker deletes the file when it stops
        } else {
            t.state = State.CANCELLED;
            discard(t);
            task = null;
            persist();
            publish(t, true);
        }
    }

    /** Forget a finished task (after install, or when the user dismisses a failure). */
    void clear(boolean deleteFile) {
        if (task == null || task.active()) return;
        if (deleteFile) discard(task);
        task = null;
        persist();
    }

    private void launch() {
        final Task t = task;
        t.state = State.CONNECTING;
        t.note = null;
        t.speed = 0;
        t.done = t.file.exists() ? t.file.length() : 0;
        long need = (t.total > 0 ? t.total - t.done : 0) + 30L * 1024 * 1024;
        long free = freeBytes();
        if (free >= 0 && free < need) {
            t.state = State.FAILED;
            t.failure = HttpDownloader.Failure.STORAGE;
            t.error = "Not enough free storage. " + Fmt.bytes(need) + " is needed but only " + Fmt.bytes(free) + " is free.";
            publish(t, true);
            return;
        }
        startService();
        final HttpDownloader d = new HttpDownloader(t.app.apkUrl, t.file, t.validator, t.total, Fmt.userAgent(ctx), new HttpDownloader.Listener() {
            long sampleAt = System.nanoTime(), sampleBytes = -1;

            @Override public void onProgress(long done, long total) {
                t.done = done;
                if (total > 0) t.total = total;
                long now = System.nanoTime();
                if (sampleBytes < 0) { sampleBytes = done; sampleAt = now; }
                double dt = (now - sampleAt) / 1e9;
                if (dt >= 0.5) {
                    double inst = (done - sampleBytes) / dt;
                    t.speed = t.speed <= 0 ? inst : t.speed * 0.7 + inst * 0.3;
                    sampleAt = now;
                    sampleBytes = done;
                }
                if (t.state != State.DOWNLOADING) { t.state = State.DOWNLOADING; t.note = null; publish(t, true); }
                else publish(t, false);
            }

            @Override public void onRetrying(int attempt, int secondsLeft, String reason) {
                t.state = State.RETRYING;
                t.speed = 0;
                sampleBytes = -1;
                t.note = secondsLeft > 0 ? reason + " — retrying in " + secondsLeft + " s" : "Reconnecting…";
                publish(t, true);
            }

            @Override public void onConnected(long total, boolean resumable) {
                if (total > 0) t.total = total;
                t.resumable = resumable;
                main.post(Downloads.this::persist);
            }
        });
        downloader = d;
        Thread worker = new Thread(() -> {
            HttpDownloader.Result r = d.run();
            t.validator = r.validator;
            t.resumable = r.resumable;
            if (r.total > 0) t.total = r.total;
            switch (r.outcome) {
                case COMPLETE:
                    t.state = State.VERIFYING;
                    t.speed = 0;
                    publish(t, true);
                    verify(t);
                    break;
                case PAUSED:
                    t.state = State.PAUSED;
                    t.speed = 0;
                    break;
                case CANCELLED:
                    t.state = State.CANCELLED;
                    //noinspection ResultOfMethodCallIgnored
                    t.file.delete();
                    break;
                default:
                    t.state = State.FAILED;
                    t.failure = r.failure;
                    t.error = r.message;
                    if (r.failure == HttpDownloader.Failure.NOT_FOUND || r.failure == HttpDownloader.Failure.SIZE_MISMATCH) {
                        //noinspection ResultOfMethodCallIgnored
                        t.file.delete();
                    }
            }
            main.post(() -> {
                if (downloader == d) downloader = null;
                if (t.state == State.CANCELLED && task == t) task = null;
                persist();
                publish(t, true);
            });
        }, "apk-download");
        worker.start();
        publish(t, true);
    }

    private void verify(Task t) {
        long len = t.file.length();
        if (t.total > 0 && len != t.total) {
            //noinspection ResultOfMethodCallIgnored
            t.file.delete();
            t.state = State.FAILED;
            t.failure = HttpDownloader.Failure.SIZE_MISMATCH;
            t.error = "The download was incomplete. Please try again.";
            return;
        }
        PackageInfo pi = null;
        try {
            pi = ctx.getPackageManager().getPackageArchiveInfo(t.file.getPath(), 0);
        } catch (RuntimeException ignored) { }
        if (pi == null) {
            //noinspection ResultOfMethodCallIgnored
            t.file.delete();
            t.state = State.FAILED;
            t.failure = HttpDownloader.Failure.SIZE_MISMATCH;
            t.error = "The downloaded file is damaged or is not a valid Android app. Please try again.";
            return;
        }
        t.archivePackage = pi.packageName;
        t.archiveVersionCode = Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        if (Build.VERSION.SDK_INT < 24) {
            //noinspection ResultOfMethodCallIgnored
            t.file.setReadable(true, false);   // Android 6 installer can only read it via file:// on shared storage
        }
        t.state = State.READY;
        Catalog.reportDownload(t.app.id, Fmt.userAgent(ctx));
    }

    /** Version code of an installed package, or -1. */
    static long installedVersion(Context c, String pkg) {
        if (pkg == null || pkg.isEmpty()) return -1;
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(pkg, 0);
            return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return -1;
        }
    }

    long freeBytes() {
        try {
            return new StatFs(dir.getPath()).getAvailableBytes();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    /** Throttled on the calling (worker) thread first, so the main thread only ever sees ~5 updates per second. */
    private void publish(Task t, boolean force) {
        long ms = android.os.SystemClock.uptimeMillis();
        if (!force && ms - lastPost < 200) return;
        lastPost = ms;
        if (Looper.myLooper() == Looper.getMainLooper()) dispatch(t);
        else main.post(() -> dispatch(t));
    }

    private void dispatch(Task t) {
        for (Observer o : observers) o.onTask(t);
    }

    private void startService() {
        Intent i = new Intent(ctx, DownloadService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
            else ctx.startService(i);
        } catch (RuntimeException ignored) {
            // Background-start restrictions: the download still runs while the app is open.
        }
    }

    private void discard(Task t) {
        if (t.file != null) //noinspection ResultOfMethodCallIgnored
            t.file.delete();
    }

    /* ---------- persistence: survive process death and resume with HTTP Range ---------- */

    private void persist() {
        SharedPreferences.Editor e = prefs.edit().clear();
        Task t = task;
        if (t != null && t.state != State.CANCELLED) {
            try {
                e.putString("app", t.app.toJson().toString());
                e.putString("validator", t.validator);
                e.putLong("total", t.total);
                e.putBoolean("ready", t.state == State.READY);
                e.putString("pkg", t.archivePackage);
                e.putLong("vc", t.archiveVersionCode);
                e.putLong("at", System.currentTimeMillis());
            } catch (JSONException ignored) { }
        }
        e.apply();
    }

    private void restore() {
        String json = prefs.getString("app", null);
        Task t = null;
        if (json != null) {
            try {
                t = new Task();
                t.app = Catalog.App.fromJson(new JSONObject(json));
                t.file = new File(dir, "dl-" + safe(t.app.id) + ".apk");
                t.validator = prefs.getString("validator", null);
                t.total = prefs.getLong("total", -1);
                t.done = t.file.length();
                t.archivePackage = prefs.getString("pkg", null);
                t.archiveVersionCode = prefs.getLong("vc", -1);
                boolean ready = prefs.getBoolean("ready", false);
                long age = System.currentTimeMillis() - prefs.getLong("at", 0);
                if (!t.file.exists() || age > 3L * 24 * 3600 * 1000) t = null;
                else if (ready && t.total > 0 && t.file.length() == t.total) t.state = State.READY;
                else t.state = State.PAUSED;
            } catch (JSONException e) {
                t = null;
            }
        }
        task = t;
        // Remove anything else left in the download folder (old builds, abandoned files).
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) {
            if (task == null || !f.equals(task.file)) //noinspection ResultOfMethodCallIgnored
                f.delete();
        }
        if (task == null) prefs.edit().clear().apply();
    }

    private static String safe(String s) { return s.replaceAll("[^A-Za-z0-9_-]", ""); }
}
