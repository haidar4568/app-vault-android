package com.jclicktv.appvault;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Exercises resume, interruption, If-Range, and failure handling against a local HTTP server. */
public class HttpDownloaderTest {

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private ServerSocket server;
    private volatile byte[] body;
    private volatile String etag = "\"v1\"";
    private volatile int dropAfterBytes = -1;     // close the socket after sending this many bytes ...
    private final AtomicInteger dropsLeft = new AtomicInteger();   // ... this many times
    private volatile boolean ignoreRange;
    private volatile int status = 200;
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicInteger rangeRequests = new AtomicInteger();
    private String url;

    @Before public void start() throws IOException {
        body = new byte[12 * 1024 * 1024 + 123];
        new Random(42).nextBytes(body);
        server = new ServerSocket();
        server.bind(new InetSocketAddress("127.0.0.1", 0));
        url = "http://127.0.0.1:" + server.getLocalPort() + "/app.apk";
        ServerSocket ss = server;
        Thread t = new Thread(() -> {
            while (!ss.isClosed()) {
                try {
                    Socket s = ss.accept();
                    new Thread(() -> { try { serve(new Ex(s)); } catch (IOException ignored) { } }).start();
                } catch (IOException e) { return; }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    @After public void stop() throws IOException { server.close(); }

    /** Minimal HTTP/1.1 exchange over a raw socket (one request per connection). */
    private static final class Ex {
        final Socket s;
        final Map<String, String> req = new HashMap<>();
        final Map<String, String> resp = new java.util.LinkedHashMap<>();
        OutputStream out;
        Ex(Socket s) throws IOException {
            this.s = s;
            BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.ISO_8859_1));
            in.readLine();
            String line;
            while ((line = in.readLine()) != null && !line.isEmpty()) {
                int c = line.indexOf(':');
                if (c > 0) req.put(line.substring(0, c).trim().toLowerCase(), line.substring(c + 1).trim());
            }
        }
        String header(String k) { return req.get(k.toLowerCase()); }
        void set(String k, String v) { resp.put(k, v); }
        void send(int code, long len) throws IOException {
            StringBuilder sb = new StringBuilder("HTTP/1.1 ").append(code).append(code == 206 ? " Partial Content" : code == 200 ? " OK" : " Status").append("\r\n");
            for (Map.Entry<String, String> e : resp.entrySet()) sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            sb.append("Content-Length: ").append(Math.max(0, len)).append("\r\nConnection: close\r\n\r\n");
            out = s.getOutputStream();
            out.write(sb.toString().getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
        }
        void close() { try { s.close(); } catch (IOException ignored) { } }
    }

    private void serve(Ex ex) throws IOException {
        requests.incrementAndGet();
        byte[] b = body;
        if (status != 200) { ex.send(status, 0); ex.close(); return; }
        ex.set("ETag", etag);
        ex.set("Content-Type", "application/vnd.android.package-archive");
        int start = 0;
        String range = ex.header("Range");
        String ifRange = ex.header("If-Range");
        boolean partial = false;
        if (range != null && !ignoreRange && (ifRange == null || ifRange.equals(etag))) {
            Matcher m = Pattern.compile("bytes=(\\d+)-").matcher(range);
            if (m.find()) {
                start = Integer.parseInt(m.group(1));
                if (start >= b.length) {
                    ex.set("Content-Range", "bytes */" + b.length);
                    ex.send(416, 0);
                    ex.close();
                    return;
                }
                partial = true;
                rangeRequests.incrementAndGet();
            }
        }
        if (!ignoreRange) ex.set("Accept-Ranges", "bytes");
        int len = b.length - start;
        if (partial) ex.set("Content-Range", "bytes " + start + "-" + (b.length - 1) + "/" + b.length);
        ex.send(partial ? 206 : 200, len);
        OutputStream out = ex.out;
        int sent = 0;
        boolean drop = dropAfterBytes > 0 && dropsLeft.getAndDecrement() > 0;
        try {
            while (sent < len) {
                int n = Math.min(64 * 1024, len - sent);
                if (drop && sent + n > dropAfterBytes) {
                    out.write(b, start + sent, Math.max(0, dropAfterBytes - sent));
                    out.flush();
                    // Abort the TCP connection mid-body, as a flaky network would.
                    ex.close();
                    return;
                }
                out.write(b, start + sent, n);
                sent += n;
            }
        } catch (IOException ignored) {
            // client went away (pause/cancel)
        }
        ex.close();
    }

    private static class Rec implements HttpDownloader.Listener {
        volatile long lastDone;
        final AtomicInteger retries = new AtomicInteger();
        @Override public void onProgress(long done, long total) { lastDone = done; }
        @Override public void onRetrying(int attempt, int secondsLeft, String reason) { if (secondsLeft == 0) retries.incrementAndGet(); }
        @Override public void onConnected(long total, boolean resumable) { }
    }

    private HttpDownloader dl(File f, String validator, Rec r) {
        HttpDownloader d = new HttpDownloader(url, f, validator, -1, "test", r);
        d.maxBackoffSeconds = 1;
        return d;
    }

    @Test public void downloadsCompleteFile() throws IOException {
        File f = tmp.newFile("a.apk");
        Rec r = new Rec();
        HttpDownloader.Result res = dl(f, null, r).run();
        assertEquals(HttpDownloader.Outcome.COMPLETE, res.outcome);
        assertEquals(body.length, res.total);
        assertTrue(res.resumable);
        assertArrayEquals(body, Files.readAllBytes(f.toPath()));
    }

    @Test public void resumesAfterConnectionDrops() throws IOException {
        File f = tmp.newFile("b.apk");
        dropAfterBytes = 3 * 1024 * 1024;
        dropsLeft.set(2);
        Rec r = new Rec();
        HttpDownloader.Result res = dl(f, null, r).run();
        assertEquals(HttpDownloader.Outcome.COMPLETE, res.outcome);
        assertArrayEquals(body, Files.readAllBytes(f.toPath()));
        assertTrue("expected Range requests after drops, got " + rangeRequests.get(), rangeRequests.get() >= 2);
        assertTrue(r.retries.get() >= 2);
    }

    @Test public void pauseThenResumeContinuesFromPartialFile() throws Exception {
        File f = tmp.newFile("c.apk");
        Rec r = new Rec();
        HttpDownloader d = dl(f, null, r);
        final HttpDownloader.Result[] out = new HttpDownloader.Result[1];
        dropAfterBytes = -1;
        Thread t = new Thread(() -> out[0] = d.run());
        t.start();
        while (r.lastDone < 2 * 1024 * 1024) Thread.sleep(2);
        d.requestPause();
        t.join(10_000);
        assertEquals(HttpDownloader.Outcome.PAUSED, out[0].outcome);
        long partial = f.length();
        assertTrue(partial > 0 && partial < body.length);
        HttpDownloader.Result res = dl(f, out[0].validator, new Rec()).run();
        assertEquals(HttpDownloader.Outcome.COMPLETE, res.outcome);
        assertArrayEquals(body, Files.readAllBytes(f.toPath()));
        assertTrue(rangeRequests.get() >= 1);
    }

    @Test public void restartsWhenServerFileChangedBetweenAttempts() throws Exception {
        File f = tmp.newFile("d.apk");
        byte[] old = new byte[body.length];
        System.arraycopy(body, 0, old, 0, body.length);
        Files.write(f.toPath(), java.util.Arrays.copyOf(old, 4 * 1024 * 1024));   // partial of the OLD file
        byte[] fresh = new byte[9 * 1024 * 1024];
        new Random(7).nextBytes(fresh);
        body = fresh;
        etag = "\"v2\"";
        HttpDownloader.Result res = dl(f, "\"v1\"", new Rec()).run();      // If-Range "v1" no longer matches
        assertEquals(HttpDownloader.Outcome.COMPLETE, res.outcome);
        assertArrayEquals(fresh, Files.readAllBytes(f.toPath()));
        assertEquals("\"v2\"", res.validator);
    }

    @Test public void serverIgnoringRangeStillProducesCorrectFile() throws IOException {
        File f = tmp.newFile("e.apk");
        ignoreRange = true;
        dropAfterBytes = 5 * 1024 * 1024;
        dropsLeft.set(1);
        HttpDownloader.Result res = dl(f, null, new Rec()).run();
        assertEquals(HttpDownloader.Outcome.COMPLETE, res.outcome);
        assertArrayEquals(body, Files.readAllBytes(f.toPath()));
    }

    @Test public void alreadyCompletePartialIsAccepted() throws IOException {
        File f = tmp.newFile("f.apk");
        Files.write(f.toPath(), body);
        HttpDownloader.Result res = new HttpDownloader(url, f, etag, -1, "test", new Rec()).run();   // 416 path
        assertEquals(HttpDownloader.Outcome.COMPLETE, res.outcome);
        assertArrayEquals(body, Files.readAllBytes(f.toPath()));
    }

    @Test public void missingFileFailsWithNotFound() throws IOException {
        status = 404;
        HttpDownloader.Result res = dl(tmp.newFile("g.apk"), null, new Rec()).run();
        assertEquals(HttpDownloader.Outcome.FAILED, res.outcome);
        assertEquals(HttpDownloader.Failure.NOT_FOUND, res.failure);
    }

    @Test public void unreachableServerGivesUpAfterStallLimit() throws IOException {
        server.close();
        HttpDownloader d = dl(tmp.newFile("h.apk"), null, new Rec());
        d.stallLimitMs = 2500;
        long t0 = System.currentTimeMillis();
        HttpDownloader.Result res = d.run();
        assertEquals(HttpDownloader.Outcome.FAILED, res.outcome);
        assertEquals(HttpDownloader.Failure.NETWORK, res.failure);
        assertTrue(System.currentTimeMillis() - t0 < 15_000);
    }

    @Test public void cancelStopsPromptly() throws Exception {
        File f = tmp.newFile("i.apk");
        Rec r = new Rec();
        HttpDownloader d = dl(f, null, r);
        final HttpDownloader.Result[] out = new HttpDownloader.Result[1];
        Thread t = new Thread(() -> out[0] = d.run());
        t.start();
        while (r.lastDone < 1024 * 1024) Thread.sleep(2);
        d.requestCancel();
        t.join(5000);
        assertEquals(HttpDownloader.Outcome.CANCELLED, out[0].outcome);
    }

    @Test public void contentRangeParsing() {
        assertEquals(100, HttpDownloader.startFromContentRange("bytes 100-199/200"));
        assertEquals(200, HttpDownloader.totalFromContentRange("bytes 100-199/200"));
        assertEquals(-1, HttpDownloader.totalFromContentRange("bytes */*"));
    }
}
