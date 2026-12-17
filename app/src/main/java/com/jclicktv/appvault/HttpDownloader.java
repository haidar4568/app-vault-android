package com.jclicktv.appvault;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;

/**
 * Single-connection, resumable HTTP downloader (plain Java, no Android APIs so it can be unit tested).
 *
 * - Streams straight to disk with a large buffer; never holds the file in memory.
 * - Resumes with "Range: bytes=N-" guarded by If-Range, so a file that changed on the server restarts cleanly.
 * - Retries transient network failures with back-off and continues from the last byte written.
 * - Pause / cancel are cooperative and take effect within one read (or one back-off tick).
 */
public final class HttpDownloader {

    public enum Outcome { COMPLETE, PAUSED, CANCELLED, FAILED }

    public enum Failure { NONE, NETWORK, NOT_FOUND, HTTP, STORAGE, SIZE_MISMATCH }

    public interface Listener {
        /** Bytes on disk so far and total size (-1 if unknown). Called on the download thread. */
        void onProgress(long done, long total);

        /** Waiting to retry after a connection problem. secondsLeft counts down; 0 = reconnecting now. */
        void onRetrying(int attempt, int secondsLeft, String reason);

        /** Connected and receiving data. resumable = server honours Range requests. */
        void onConnected(long total, boolean resumable);
    }

    public static final class Result {
        public Outcome outcome;
        public Failure failure = Failure.NONE;
        public int httpCode;
        public String message;
        public long total = -1;
        public boolean resumable;
        public String validator;
    }

    private static final int BUFFER = 128 * 1024;
    private static final int CONNECT_TIMEOUT = 15_000;
    private static final int READ_TIMEOUT = 25_000;

    private final String url;
    private final File file;
    private final String userAgent;
    private final Listener listener;
    /** Give up after this long without receiving a single byte. */
    long stallLimitMs = 3 * 60_000L;
    /** Upper bound for the back-off between attempts (seconds). */
    int maxBackoffSeconds = 10;

    private volatile boolean pause, cancel;
    private volatile HttpURLConnection active;
    private String validator;   // ETag or Last-Modified from the first response, used for If-Range
    private long total = -1;

    public HttpDownloader(String url, File file, String validator, long knownTotal, String userAgent, Listener listener) {
        this.url = url;
        this.file = file;
        this.validator = validator;
        this.total = knownTotal;
        this.userAgent = userAgent;
        this.listener = listener;
    }

    public void requestPause() { pause = true; abortConnection(); }

    public void requestCancel() { cancel = true; abortConnection(); }

    private void abortConnection() {
        HttpURLConnection c = active;
        if (c != null) {
            try { c.disconnect(); } catch (Throwable ignored) { }
        }
    }

    public Result run() {
        Result r = new Result();
        long lastByteAt = System.currentTimeMillis();
        int attempt = 0;
        boolean resumable = false;
        while (true) {
            if (cancel) return done(r, Outcome.CANCELLED, resumable);
            if (pause) return done(r, Outcome.PAUSED, resumable);
            long have = file.exists() ? file.length() : 0;
            if (total > 0 && have == total && validator != null) return done(r, Outcome.COMPLETE, resumable);
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                active = c;
                c.setConnectTimeout(CONNECT_TIMEOUT);
                c.setReadTimeout(READ_TIMEOUT);
                c.setInstanceFollowRedirects(true);
                c.setUseCaches(false);
                c.setRequestProperty("Accept-Encoding", "identity");   // keep Content-Length + Range exact
                c.setRequestProperty("User-Agent", userAgent);
                if (have > 0) {
                    c.setRequestProperty("Range", "bytes=" + have + "-");
                    if (validator != null) c.setRequestProperty("If-Range", validator);
                }
                int code = c.getResponseCode();
                if (cancel) return done(r, Outcome.CANCELLED, resumable);
                if (pause) return done(r, Outcome.PAUSED, resumable);

                if (code == 416 && have > 0) {
                    long t = totalFromContentRange(c.getHeaderField("Content-Range"));
                    if (t > 0 && t == have) { total = t; return done(r, Outcome.COMPLETE, resumable); }
                    truncate(0);           // stale partial file: start again
                    validator = null;
                    continue;
                }
                if (code == 404 || code == 410) return fail(r, Failure.NOT_FOUND, code, "This file is no longer available on the server.");
                if (code >= 500 || code == 408 || code == 429) throw new IOException("Server busy (HTTP " + code + ")");
                if (code != 200 && code != 206) return fail(r, Failure.HTTP, code, "The server answered HTTP " + code + ".");

                String newValidator = c.getHeaderField("ETag");
                if (newValidator == null || newValidator.startsWith("W/")) newValidator = c.getHeaderField("Last-Modified");
                String acceptRanges = c.getHeaderField("Accept-Ranges");
                long start;
                if (code == 206) {
                    start = startFromContentRange(c.getHeaderField("Content-Range"));
                    long t = totalFromContentRange(c.getHeaderField("Content-Range"));
                    if (start != have) { truncate(0); validator = null; disconnect(c); continue; }
                    if (t > 0) total = t;
                    resumable = true;
                } else {
                    // Full body: either a fresh download, the server ignored Range, or the file changed (If-Range).
                    start = 0;
                    long len = parseLong(c.getHeaderField("Content-Length"));
                    total = len >= 0 ? len : -1;
                    resumable = acceptRanges != null && acceptRanges.toLowerCase(java.util.Locale.ROOT).contains("bytes");
                }
                if (newValidator != null) validator = newValidator;
                listener.onConnected(total, resumable);

                attempt = 0;
                long written = copy(c.getInputStream(), start);
                if (written > 0) lastByteAt = System.currentTimeMillis();
                if (cancel) return done(r, Outcome.CANCELLED, resumable);
                if (pause) return done(r, Outcome.PAUSED, resumable);
                long now = file.length();
                if (total < 0) { total = now; return done(r, Outcome.COMPLETE, resumable); }
                if (now == total) return done(r, Outcome.COMPLETE, resumable);
                if (now > total) { truncate(0); validator = null; return fail(r, Failure.SIZE_MISMATCH, 0, "The download size did not match. Please try again."); }
                throw new IOException("Connection closed early");
            } catch (StorageException e) {
                return fail(r, Failure.STORAGE, 0, e.getMessage());
            } catch (IOException e) {
                if (cancel) return done(r, Outcome.CANCELLED, resumable);
                if (pause) return done(r, Outcome.PAUSED, resumable);
                if (file.exists() && file.length() > have) lastByteAt = System.currentTimeMillis();
                if (System.currentTimeMillis() - lastByteAt > stallLimitMs) {
                    return fail(r, Failure.NETWORK, 0, describe(e));
                }
                attempt++;
                int wait = Math.min(maxBackoffSeconds, 1 << Math.min(attempt - 1, 4));
                for (int s = wait; s > 0; s--) {
                    listener.onRetrying(attempt, s, describe(e));
                    if (!sleepInterruptibly(1000)) break;
                    if (cancel || pause) break;
                }
                listener.onRetrying(attempt, 0, describe(e));
            } finally {
                disconnect(c);
                active = null;
            }
        }
    }

    private long copy(InputStream in, long start) throws IOException {
        long have = file.exists() ? file.length() : 0;
        if (start == 0 && have > 0) truncate(0);
        long written = 0;
        FileOutputStream out;
        try {
            out = new FileOutputStream(file, start > 0);
        } catch (IOException e) {
            throw new StorageException("Cannot write the download to storage.");
        }
        byte[] buf = new byte[BUFFER];
        long done = start;
        try (InputStream src = in; FileOutputStream dst = out) {
            int n;
            while (!cancel && !pause && (n = src.read(buf)) != -1) {
                try {
                    dst.write(buf, 0, n);
                } catch (IOException e) {
                    throw new StorageException("Not enough storage space to finish the download.");
                }
                done += n;
                written += n;
                listener.onProgress(done, total);
            }
        } catch (StorageException e) {
            throw e;
        } catch (IOException e) {
            if (cancel || pause) return written;
            throw e;
        }
        return written;
    }

    private void truncate(long len) throws StorageException {
        try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
            raf.setLength(len);
        } catch (IOException e) {
            throw new StorageException("Cannot write the download to storage.");
        }
    }

    private Result done(Result r, Outcome o, boolean resumable) {
        r.outcome = o;
        r.total = total;
        r.resumable = resumable;
        r.validator = validator;
        return r;
    }

    private Result fail(Result r, Failure f, int code, String msg) {
        r.failure = f;
        r.httpCode = code;
        r.message = msg;
        return done(r, Outcome.FAILED, r.resumable);
    }

    private static void disconnect(HttpURLConnection c) {
        if (c != null) try { c.disconnect(); } catch (Throwable ignored) { }
    }

    private boolean sleepInterruptibly(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (cancel || pause) return false;
            try { Thread.sleep(100); } catch (InterruptedException e) { return false; }
        }
        return true;
    }

    static String describe(IOException e) {
        if (e instanceof UnknownHostException) return "No internet connection";
        if (e instanceof SocketTimeoutException) return "The connection timed out";
        String m = e.getMessage();
        if (m != null && m.startsWith("Server busy")) return m;
        return "Connection interrupted";
    }

    static long parseLong(String v) {
        if (v == null) return -1;
        try { return Long.parseLong(v.trim()); } catch (NumberFormatException e) { return -1; }
    }

    static long totalFromContentRange(String v) {
        if (v == null) return -1;
        int slash = v.lastIndexOf('/');
        if (slash < 0) return -1;
        try { return Long.parseLong(v.substring(slash + 1).trim()); } catch (NumberFormatException e) { return -1; }
    }

    static long startFromContentRange(String v) {
        if (v == null) return -1;
        try {
            String s = v.trim();
            int sp = s.indexOf(' ');
            int dash = s.indexOf('-', sp);
            return Long.parseLong(s.substring(sp + 1, dash).trim());
        } catch (RuntimeException e) {
            return -1;
        }
    }

    static final class StorageException extends IOException {
        StorageException(String m) { super(m); }
    }
}
