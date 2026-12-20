package com.jclicktv.appvault;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.app.Application;

import static org.robolectric.Shadows.shadowOf;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Looper;
import android.view.View;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.RuntimeEnvironment;

import java.io.File;
import java.io.FileOutputStream;
import java.time.Duration;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.List;

/**
 * End-to-end check of the app's real catalogue and download code against a running JC App Store website at
 * Catalog.BASE (https://jclicktv.com/jcappstore/). Skipped unless run with -PsiteTest=<truststore> (see
 * app/build.gradle), e.g. against a test copy of the site; never run against the live site by default.
 * -PsiteWebroot=<dir> lets the test compare downloads byte-for-byte with the files on the server.
 */
@RunWith(RobolectricTestRunner.class)
public class SiteContractTest {
    private Application app;
    private File webroot;

    @Before
    public void setUp() {
        assumeTrue("site test not enabled", Boolean.getBoolean("jcas.site"));
        app = RuntimeEnvironment.getApplication();
        Catalog.apiUrl = Catalog.API;
        String w = System.getProperty("jcas.webroot");
        webroot = w == null ? null : new File(w);
    }

    private static final HttpDownloader.Listener QUIET = new HttpDownloader.Listener() {
        @Override public void onProgress(long done, long total) { }
        @Override public void onRetrying(int attempt, int secondsLeft, String reason) { }
        @Override public void onConnected(long total, boolean resumable) { }
    };

    private static String sha(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(Files.readAllBytes(f.toPath()));
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private File serverFile(String url) {
        if (webroot == null) return null;
        String rel = url.substring(Catalog.BASE.length());
        return rel.startsWith("storage/") ? new File(webroot, rel) : null;
    }

    @Test
    public void catalogueDownloadResumeLegacyRedirectAndStats() throws Exception {
        Catalog catalog = new Catalog(app);
        Catalog.Result r = catalog.fetch("JCAppStore-test");
        assertNotNull("catalogue error: " + r.error, r.apps);
        assertFalse("catalogue has apps", r.apps.isEmpty());
        for (Catalog.App a : r.apps) {
            assertTrue(a.apkUrl, a.apkUrl.startsWith(Catalog.BASE));
            if (a.logoUrl != null) assertTrue(a.logoUrl, a.logoUrl.startsWith(Catalog.BASE));
        }
        // Second request: ETag -> 304, cached copy still parses with the same links.
        Catalog.Result again = catalog.fetch("JCAppStore-test");
        assertTrue("304 Not Modified on refresh", again.notModified);
        List<Catalog.App> cached = catalog.cached();
        assertEquals(r.apps.size(), cached.size());
        assertEquals(r.apps.get(0).apkUrl, cached.get(0).apkUrl);

        // Full download of the smallest app.
        Catalog.App a = r.apps.get(0);
        for (Catalog.App x : r.apps) if (x.size > 0 && x.size < a.size) a = x;
        File out = new File(app.getCacheDir(), "contract.apk");
        out.delete();
        HttpDownloader.Result d = new HttpDownloader(a.apkUrl, out, null, a.size, "JCAppStore-test", QUIET).run();
        assertEquals(HttpDownloader.Outcome.COMPLETE, d.outcome);
        assertEquals(a.size, out.length());
        File onServer = serverFile(a.apkUrl);
        if (onServer != null) assertEquals("byte-identical to server file", sha(onServer), sha(out));
        String full = sha(out);

        // Resume: keep the first 40 %, the rest must come from a Range request.
        try (RandomAccessFile raf = new RandomAccessFile(out, "rw")) { raf.setLength((long) (a.size * 0.4)); }
        HttpDownloader.Result resumed = new HttpDownloader(a.apkUrl, out, d.validator, a.size, "JCAppStore-test", QUIET).run();
        assertEquals(HttpDownloader.Outcome.COMPLETE, resumed.outcome);
        assertTrue("server supports resume", resumed.resumable);
        assertEquals(full, sha(out));

        // A link saved by an older version under /apps1/ is mapped to the new folder...
        String legacy = a.apkUrl.replace("/jcappstore/", "/apps1/");
        assertEquals(a.apkUrl, Catalog.resolve(legacy));
        // ...and even the raw old address still downloads through the server's redirect.
        File viaOld = new File(app.getCacheDir(), "legacy.apk");
        viaOld.delete();
        HttpDownloader.Result old = new HttpDownloader(legacy, viaOld, null, a.size, "JCAppStore-test", QUIET).run();
        assertEquals(HttpDownloader.Outcome.COMPLETE, old.outcome);
        assertEquals(full, sha(viaOld));

        // Completed download is counted in the admin statistics (POST ?api=hit on the new URL).
        if (webroot != null) {
            File stats = new File(webroot, "storage/stats.json");
            int before = count(stats, a.id);
            Catalog.reportDownload(a.id, "JCAppStore-test");
            int after = before;
            for (int i = 0; i < 50 && after == before; i++) { Thread.sleep(100); after = count(stats, a.id); }
            assertEquals("download counted once", before + 1, after);
        }
    }

    private static int count(File stats, String id) throws Exception {
        if (!stats.exists()) return 0;
        return new JSONObject(new String(Files.readAllBytes(stats.toPath()), StandardCharsets.UTF_8)).optInt(id, 0);
    }

    private static void waitFor(String what, java.util.function.BooleanSupplier c) throws Exception {
        long end = System.currentTimeMillis() + 20_000;
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle();
            if (c.getAsBoolean()) return;
            Thread.sleep(50);
        }
        throw new AssertionError("timed out: " + what);
    }

    /**
     * The real TV screen against the website: logos come from the server's display files (the Downloader tile must
     * fill its rounded box), and a change on the server shows up in the open app on the next automatic check.
     */
    @Test
    @Config(sdk = 34, qualifiers = "en-w960dp-h540dp-land-television-xhdpi")
    public void tvStoreShowsServerArtworkAndLiveChanges() throws Exception {
        assumeTrue("needs -PsiteWebroot", webroot != null);
        File db = new File(webroot, "storage/apps.json");
        byte[] original = Files.readAllBytes(db.toPath());
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = c.get();
        try {
            GridView grid = a.findViewById(R.id.grid);
            Catalog.Result live = new Catalog(app).fetch("test");
            int expected = new Catalog(app).cached().size();
            waitFor("catalogue shown", () -> grid.getAdapter() != null && grid.getAdapter().getCount() == expected && !a.isRefreshing());
            waitFor("logos loaded", () -> {
                for (int i = 0; i < grid.getChildCount(); i++)
                    if (((ImageView) grid.getChildAt(i).findViewById(R.id.logo)).getDrawable() == null) return false;
                return grid.getChildCount() > 0;
            });
            Thread.sleep(300);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400));
            boolean nativeGfx = "NATIVE".equals(System.getProperty("robolectric.graphicsMode"));
            if (nativeGfx) {
                View root = a.getWindow().getDecorView();
                Bitmap b = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
                root.draw(new Canvas(b));
                File dir = new File("build/ui-screens");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                try (FileOutputStream out = new FileOutputStream(new File(dir, "site-tv-store.png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
                for (int i = 0; i < grid.getChildCount(); i++) {
                    View card = grid.getChildAt(i);
                    if (!"Downloader".contentEquals(((TextView) card.findViewById(R.id.name)).getText())) continue;
                    View box = card.findViewById(R.id.logo_box);
                    Bitmap lb = Bitmap.createBitmap(box.getWidth(), box.getHeight(), Bitmap.Config.ARGB_8888);
                    box.draw(new Canvas(lb));
                    int w = lb.getWidth(), h = lb.getHeight();
                    // Edges and just inside the rounded corners: the orange tile, not black padding. (Points avoid the
                    // top-left/top edge, where the test picture carries marks from the screenshot it was cut from.)
                    int[][] pts = {{w / 2, h - 4}, {3, h * 2 / 3}, {w - 4, h / 2}, {(int) (w * 0.12), (int) (h * 0.88)}, {(int) (w * 0.88), (int) (h * 0.88)}};
                    int corner = lb.getPixel(w - 2, h - 2);
                    assertTrue("outside the rounded corner the art is clipped", ((corner >> 16) & 255) < 120);
                    for (int[] p : pts) {
                        int px = lb.getPixel(p[0], p[1]);
                        int r = (px >> 16) & 255, g = (px >> 8) & 255, bl = px & 255;
                        assertTrue("Downloader tile pixel at " + p[0] + "," + p[1] + " is orange, got " + r + "," + g + "," + bl,
                                r > 200 && g > 80 && g < 170 && bl < 120);
                    }
                }
            }

            // Hide the first app on the server (what Unpublish does) → gone on the next automatic check.
            JSONArray apps = new JSONArray(new String(original, StandardCharsets.UTF_8));
            String hiddenId = ((CardAdapter) grid.getAdapter()).getItem(0).id;
            for (int i = 0; i < apps.length(); i++) if (apps.getJSONObject(i).getString("id").equals(hiddenId)) apps.getJSONObject(i).put("published", false);
            Files.write(db.toPath(), apps.toString(4).getBytes(StandardCharsets.UTF_8));
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(MainActivity.AUTO_REFRESH_MS + 50));
            waitFor("unpublished app removed", () -> grid.getAdapter().getCount() == expected - 1 && !a.isRefreshing());
            // Publish it again → back.
            Files.write(db.toPath(), original);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(MainActivity.AUTO_REFRESH_MS + 50));
            waitFor("republished app back", () -> grid.getAdapter().getCount() == expected && !a.isRefreshing());
            assertEquals(hiddenId, ((CardAdapter) grid.getAdapter()).getItem(0).id);
            assertTrue(live.apps != null || live.notModified);

            // Manual order (2.2): move the last app to the top with sort_order (what "Save order" stores).
            JSONArray re = new JSONArray(new String(original, StandardCharsets.UTF_8));
            String lastId = ((CardAdapter) grid.getAdapter()).getItem(expected - 1).id;
            for (int i = 0, n = 2; i < re.length(); i++) {
                JSONObject o = re.getJSONObject(i);
                o.put("sort_order", o.getString("id").equals(lastId) ? 1 : n++);
            }
            Files.write(db.toPath(), re.toString(4).getBytes(StandardCharsets.UTF_8));
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(MainActivity.AUTO_REFRESH_MS + 50));
            waitFor("reordered by the server", () -> !a.isRefreshing() && ((CardAdapter) grid.getAdapter()).getItem(0).id.equals(lastId));
            assertEquals(expected, grid.getAdapter().getCount());
            assertEquals(hiddenId, ((CardAdapter) grid.getAdapter()).getItem(1).id);
        } finally {
            Files.write(db.toPath(), original);
            c.pause().stop().destroy();
        }
    }
}
