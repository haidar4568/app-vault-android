package com.jclicktv.appvault;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.GridView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;

import org.junit.After;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/**
 * Drives the real activity with D-pad key events (Robolectric runs the actual Android framework focus code) and
 * saves screenshots of each state to app/build/ui-screens/.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34)
public class StoreUiTest {

    private static final String[][] APPS = {
            {"Tubio", "1.0.5", "247463936", "#E53935", "#7F1414"},
            {"JC Player", "3.2.1", "48234496", "#D9B45F", "#6B5124"},
            {"StreamBox", "2.4", "91226112", "#1E88E5", "#0D3C73"},
            {"Media Center", "21.1", "86507520", "#26A69A", "#0B4A43"},
            {"Weather Live", "7.0.2", "21495808", "#FFB300", "#8A4B00"},
            {"File Commander", "5.9", "15728640", "#8E24AA", "#3E0F52"},
            {"Music Hub", "1.12", "33554432", "#43A047", "#16431A"},
            {"VPN Shield", "4.0", "27262976", "#546E7A", "#1C2A31"},
            {"Sports Center", "10.3", "62914560", "#F4511E", "#6B1E05"},
            {"Kids Zone", "2.0", "40894464", "#EC407A", "#6E0F34"},
    };

    private Application app;
    private JSONArray seedApps;
    private String seedBody;
    private FakeStore server;
    private ActivityController<MainActivity> controller;
    private MainActivity activity;

    @Before public void seed() throws Exception {
        // Hermetic: the store refresh must fail fast (offline path) instead of reaching the real website.
        Catalog.apiUrl = "http://127.0.0.1:9/no-network-in-tests";
        app = RuntimeEnvironment.getApplication();
        Field f = Downloads.class.getDeclaredField("instance");
        f.setAccessible(true);
        f.set(null, null);
        JSONArray arr = new JSONArray();
        File logos = new File(app.getCacheDir(), "logos");
        //noinspection ResultOfMethodCallIgnored
        logos.mkdirs();
        for (int i = 0; i < APPS.length; i++) {
            String id = String.format("%024x", i + 1);
            String logoRel = "storage/" + id + "-00000000" + String.format("%02x", i) + ".png";
            JSONObject o = new JSONObject()
                    .put("id", id).put("name", APPS[i][0]).put("version", APPS[i][1])
                    .put("package", "com.example.app" + i).put("versionCode", 10 + i)
                    .put("size", Long.parseLong(APPS[i][2]))
                    .put("apk", "storage/" + id + "-00000000" + String.format("%02x", i) + ".apk")
                    .put("logo", logoRel).put("fileName", APPS[i][0] + ".apk").put("updated", 1765000000L);
            arr.put(o);
            writeLogo(new File(logos, ImageLoader.hash(Catalog.resolve(logoRel))), APPS[i][0], APPS[i][3], APPS[i][4]);
        }
        seedApps = arr;
        seedBody = new JSONObject().put("apps", arr).toString();
        try (FileOutputStream out = new FileOutputStream(new File(app.getFilesDir(), "catalog.json"))) {
            out.write(seedBody.getBytes(StandardCharsets.UTF_8));
        }
    }

    @After public void stopServer() {
        if (server != null) server.stop();
        Catalog.apiUrl = "http://127.0.0.1:9/no-network-in-tests";
    }

    private static void writeLogo(File f, String name, String c1, String c2) throws Exception {
        Bitmap b = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, 512, 512, Color.parseColor(c1), Color.parseColor(c2), Shader.TileMode.CLAMP));
        c.drawRect(0, 0, 512, 512, p);
        p.setShader(null);
        p.setColor(0x33FFFFFF);
        c.drawCircle(400, 110, 190, p);
        p.setColor(Color.WHITE);
        p.setTextSize(250);
        p.setFakeBoldText(true);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText(name.substring(0, 1), 256, 345, p);
        p.setColor(0xCCFFFFFF);
        RectF r = new RectF(150, 400, 362, 420);
        c.drawRoundRect(r, 10, 10, p);
        try (FileOutputStream out = new FileOutputStream(f)) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }

    private void launch() throws Exception {
        // Android TV devices start out of touch mode (no touchscreen); Robolectric defaults to touch mode.
        boolean tv = (app.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_TYPE_MASK)
                == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION;
        if (tv) androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false);
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        activity = controller.get();
        settle(600);
    }

    /** Lets background image threads finish and the main looper / animations run. */
    private void settle(long ms) throws Exception {
        for (int i = 0; i < 8; i++) {
            Thread.sleep(40);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms / 8));
        }
    }

    /**
     * Sends a key like the real input pipeline: the view hierarchy gets it first and, if nobody consumes a D-pad
     * key, focus moves with focusSearch() — what ViewRootImpl.performFocusNavigation() does on a device (Robolectric
     * delivers keys straight to the decor view and skips that stage).
     */
    private void key(int code) throws Exception {
        View root = activity.getWindow().getDecorView();
        boolean handled = root.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
        if (!handled) {
            int dir = code == KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP : code == KeyEvent.KEYCODE_DPAD_DOWN ? View.FOCUS_DOWN
                    : code == KeyEvent.KEYCODE_DPAD_LEFT ? View.FOCUS_LEFT : code == KeyEvent.KEYCODE_DPAD_RIGHT ? View.FOCUS_RIGHT : 0;
            View f = focused();
            if (dir != 0 && f != null) {
                View next = f.focusSearch(dir);
                if (next != null && next != f) next.requestFocus(dir);
            }
        }
        root.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
        settle(200);
    }

    private void shot(String name) throws Exception {
        settle(400);
        if (!"NATIVE".equals(System.getProperty("robolectric.graphicsMode"))) return;   // screenshots need native graphics
        View root = activity.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        root.draw(new Canvas(b));
        File dir = new File("build/ui-screens");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        try (FileOutputStream out = new FileOutputStream(new File(dir, name + ".png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }

    private GridView grid() { return activity.findViewById(R.id.grid); }

    private View focused() { return activity.getWindow().getDecorView().findFocus(); }

    private Downloads.Task fakeTask(int index, Downloads.State state, long done) throws Exception {
        Catalog.App a = ((CardAdapter) grid().getAdapter()).getItem(index);
        Downloads d = Downloads.get(app);
        Downloads.Task t = new Downloads.Task();
        t.app = a;
        t.file = new File(d.dir, "dl-test.apk");
        t.total = a.size;
        t.done = done;
        t.speed = 6.4 * 1048576;
        t.resumable = true;
        t.state = state;
        Field f = Downloads.class.getDeclaredField("task");
        f.setAccessible(true);
        f.set(d, t);
        return t;
    }

    @Test
    @Config(qualifiers = "en-w960dp-h540dp-land-television-xhdpi")
    public void tvRemoteNavigationAndDownloadFlow() throws Exception {
        launch();
        GridView g = grid();
        assertEquals("5 apps per row on a 1080p TV", 5, g.getNumColumns());
        assertTrue("grid has initial focus", g.hasFocus());
        assertEquals("first app selected on start", 0, g.getSelectedItemPosition());
        shot("tv-1-store-initial-focus");

        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals(2, g.getSelectedItemPosition());
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertEquals(7, g.getSelectedItemPosition());
        shot("tv-2-store-moved-focus");
        key(KeyEvent.KEYCODE_DPAD_UP);
        assertEquals(2, g.getSelectedItemPosition());
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        key(KeyEvent.KEYCODE_DPAD_LEFT);   // extra press at the left edge: no jump, no focus loss
        assertEquals(0, g.getSelectedItemPosition());
        assertTrue(g.hasFocus());
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        assertEquals(3, g.getSelectedItemPosition());

        // Up from the first row reaches the top bar; Down returns to the grid.
        key(KeyEvent.KEYCODE_DPAD_UP);
        View f = focused();
        assertNotNull(f);
        assertTrue("top bar button focused, got " + f, f.getId() == R.id.btn_search || f.getId() == R.id.btn_about || f.getId() == R.id.btn_refresh);
        shot("tv-3-topbar-focus");
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertTrue(g.hasFocus());

        // OK on an app opens the download screen with a button focused, in one press.
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        int chosen = g.getSelectedItemPosition();
        Catalog.App chosenApp = ((CardAdapter) g.getAdapter()).getItem(chosen);
        Downloads.Task t = fakeTask(chosen, Downloads.State.DOWNLOADING, (long) (chosenApp.size * 0.42));
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        View overlay = activity.findViewById(R.id.overlay);
        assertEquals(View.VISIBLE, overlay.getVisibility());
        assertEquals(R.id.btn_primary, focused().getId());
        assertEquals("Pause", ((TextView) focused()).getText().toString());
        shot("tv-4-downloading");

        // Focus cannot escape the overlay into the grid behind it.
        key(KeyEvent.KEYCODE_DPAD_UP);
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertTrue(focused().getId() == R.id.btn_primary || focused().getId() == R.id.btn_secondary);

        // Back asks before cancelling; the safe choice is focused.
        key(KeyEvent.KEYCODE_BACK);
        assertEquals("Keep downloading", ((TextView) focused()).getText().toString());
        shot("tv-5-confirm-cancel");
        key(KeyEvent.KEYCODE_BACK);
        assertEquals(View.VISIBLE, overlay.getVisibility());

        // Completion: Install is focused automatically.
        t.state = Downloads.State.READY;
        t.done = t.total;
        activity.onTask(t);
        settle(300);
        assertEquals("Install", ((TextView) focused()).getText().toString());
        shot("tv-6-ready-to-install");

        // Failure screen offers Try again.
        t.state = Downloads.State.FAILED;
        t.done = 80L * 1048576;
        t.error = "Connection lost. Your progress is saved — choose Try again to continue.";
        t.failure = HttpDownloader.Failure.NETWORK;
        activity.onTask(t);
        settle(300);
        assertEquals("Try again", ((TextView) focused()).getText().toString());
        shot("tv-7-failed");

        // Close → focus returns to the same app card.
        key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertEquals("Close", ((TextView) focused()).getText().toString());
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        settle(300);
        assertEquals(View.GONE, overlay.getVisibility());
        assertTrue(g.hasFocus());
        assertEquals("focus restored to the previously selected app", chosen, g.getSelectedItemPosition());
        shot("tv-8-focus-restored");
    }

    @Test
    @Config(qualifiers = "en-w960dp-h540dp-land-television-xhdpi")
    public void tvSearchFiltersAndReturnsToResults() throws Exception {
        launch();
        key(KeyEvent.KEYCODE_DPAD_UP);
        View f = focused();
        if (f.getId() != R.id.btn_search) key(KeyEvent.KEYCODE_DPAD_LEFT);
        assertEquals(R.id.btn_search, focused().getId());
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        EditText search = activity.findViewById(R.id.search);
        assertTrue(search.hasFocus());
        search.setText("s");
        settle(200);
        int n = grid().getAdapter().getCount();
        assertEquals("StreamBox, File Commander, Music Hub, Sports Center, VPN Shield (s in name)", true, n >= 3 && n < APPS.length);
        shot("tv-9-search");
        key(KeyEvent.KEYCODE_DPAD_DOWN);
        assertTrue(grid().hasFocus());
        key(KeyEvent.KEYCODE_BACK);                 // first Back clears the filter
        assertEquals(APPS.length, grid().getAdapter().getCount());
    }

    @Test
    @Config(qualifiers = "en-w392dp-h850dp-port-xxhdpi")
    public void phonePortraitTwoColumns() throws Exception {
        launch();
        assertEquals(2, grid().getNumColumns());
        shot("phone-1-store");
    }

    @Test
    @Config(qualifiers = "en-w1280dp-h800dp-land-xhdpi")
    public void tabletAdaptiveGrid() throws Exception {
        launch();
        assertTrue(grid().getNumColumns() >= 6);
        shot("tablet-1-store");
    }

    @Test
    @Config(qualifiers = "en-w960dp-h540dp-land-television-xhdpi")
    public void singleAppDoesNotStretch() throws Exception {
        File c = new File(app.getFilesDir(), "catalog.json");
        JSONObject all = new JSONObject(new String(java.nio.file.Files.readAllBytes(c.toPath()), StandardCharsets.UTF_8));
        JSONArray one = new JSONArray().put(all.getJSONArray("apps").get(0));
        try (FileOutputStream out = new FileOutputStream(c)) { out.write(new JSONObject().put("apps", one).toString().getBytes(StandardCharsets.UTF_8)); }
        launch();
        View card = grid().getChildAt(0);
        assertNotNull(card);
        assertTrue("card width " + card.getWidth() + " must be a fraction of the screen", card.getWidth() < grid().getWidth() / 4);
        shot("tv-10-single-app");
    }

    /* ======================= live catalogue updates (2.1) ======================= */

    /**
     * A local stand-in for the store website: serves the catalogue with an ETag (hash of the body) and answers 304 to
     * a matching If-None-Match, like ?api=apps does. Records what clients send.
     */
    static final class FakeStore {
        final ServerSocket http;
        volatile String body;
        volatile int status = 200;
        volatile CountDownLatch gate;
        volatile String lastIfNoneMatch, lastCacheControl;
        final AtomicInteger hits = new AtomicInteger(), notModified = new AtomicInteger(), inFlight = new AtomicInteger(), maxInFlight = new AtomicInteger();

        FakeStore(String body) throws Exception {
            this.body = body;
            http = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
            Thread t = new Thread(() -> {
                while (!http.isClosed()) {
                    try {
                        Socket c = http.accept();
                        new Thread(() -> handle(c), "fake-store-conn").start();
                    } catch (java.io.IOException e) { return; }
                }
            }, "fake-store");
            t.setDaemon(true);
            t.start();
            Catalog.apiUrl = "http://127.0.0.1:" + http.getLocalPort() + "/?api=apps";
        }

        void stop() { try { http.close(); } catch (java.io.IOException ignored) { } }

        static String etag(String b) throws Exception {
            StringBuilder sb = new StringBuilder("\"c");
            for (byte x : MessageDigest.getInstance("SHA-1").digest(b.getBytes(StandardCharsets.UTF_8))) sb.append(String.format("%02x", x));
            return sb.append('"').toString();
        }

        private void handle(Socket c) {
            int now = inFlight.incrementAndGet();
            maxInFlight.accumulateAndGet(now, Math::max);
            try (Socket sock = c) {
                BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.ISO_8859_1));
                if (in.readLine() == null) return;
                String inm = null, cc = null, line;
                while ((line = in.readLine()) != null && !line.isEmpty()) {
                    int i = line.indexOf(':');
                    if (i < 0) continue;
                    String k = line.substring(0, i).trim().toLowerCase(java.util.Locale.ROOT), v = line.substring(i + 1).trim();
                    if (k.equals("if-none-match")) inm = v;
                    if (k.equals("cache-control")) cc = v;
                }
                hits.incrementAndGet();
                lastIfNoneMatch = inm;
                lastCacheControl = cc;
                CountDownLatch g = gate;
                if (g != null) g.await(10, TimeUnit.SECONDS);
                OutputStream out = sock.getOutputStream();
                if (status != 200) {
                    out.write(("HTTP/1.1 " + status + " Unavailable\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                    return;
                }
                String b = body, tag = etag(b);
                if (tag.equals(inm)) {
                    notModified.incrementAndGet();
                    out.write(("HTTP/1.1 304 Not Modified\r\nETag: " + tag + "\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                    return;
                }
                byte[] payload = b.getBytes(StandardCharsets.UTF_8);
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nETag: " + tag
                        + "\r\nCache-Control: no-cache\r\nContent-Length: " + payload.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                out.write(payload);
                out.flush();
            } catch (Exception ignored) {
            } finally {
                inFlight.decrementAndGet();
            }
        }
    }

    private void waitFor(String what, BooleanSupplier cond) throws Exception {
        long end = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idle();
            if (cond.getAsBoolean()) return;
            Thread.sleep(25);
        }
        throw new AssertionError("timed out waiting for: " + what);
    }

    /** Lets the automatic refresh fire (it runs on the main looper clock) and waits until its result is applied. */
    private void autoRefreshTick() throws Exception {
        int before = server.hits.get();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(MainActivity.AUTO_REFRESH_MS + 50));
        waitFor("automatic refresh request", () -> server.hits.get() > before);
        waitFor("refresh applied", () -> !activity.isRefreshing());
        settle(200);
    }

    private JSONObject appJson(int i, String name, String version, long vcode, long size) throws Exception {
        String id = String.format("%024x", i + 1);
        String logoRel = "storage/" + id + "-00000000" + String.format("%02x", i) + ".png";
        File logo = new File(new File(app.getCacheDir(), "logos"), ImageLoader.hash(Catalog.resolve(logoRel)));
        if (!logo.exists()) writeLogo(logo, name, "#FFB300", "#6B3A00");   // logos never come from the network in tests
        return new JSONObject().put("id", id).put("name", name).put("version", version).put("package", "com.example.app" + i)
                .put("versionCode", vcode).put("size", size)
                .put("apk", "storage/" + id + "-00000000" + String.format("%02x", i) + ".apk")
                .put("logo", logoRel).put("fileName", name + ".apk").put("updated", 1766000000L);
    }

    private static String body(JSONArray apps) throws Exception { return new JSONObject().put("apps", apps).toString(); }

    private JSONArray copy(JSONArray a) throws Exception { return new JSONArray(a.toString()); }

    private CardAdapter adapter() { return (CardAdapter) grid().getAdapter(); }

    private Set<String> ids() {
        Set<String> s = new HashSet<>();
        for (int i = 0; i < adapter().getCount(); i++) assertTrue("no duplicate cards", s.add(adapter().getItem(i).id));
        return s;
    }

    private TextView statusChip() { return activity.findViewById(R.id.offline); }

    private void launchWithServer() throws Exception {
        server = new FakeStore(seedBody);
        launch();
        waitFor("first refresh", () -> server.hits.get() >= 1 && !activity.isRefreshing());
        settle(200);
    }

    @Test
    @Config(qualifiers = "en-w960dp-h540dp-land-television-xhdpi")
    public void newAndChangedAppsAppearInAnOpenApp() throws Exception {
        launchWithServer();
        assertEquals("the first check of an unchanged store sends no new list", APPS.length, adapter().getCount());
        assertEquals("no-cache", server.lastCacheControl);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        String focusedId = adapter().getItem(grid().getSelectedItemPosition()).id;

        // Nothing changed: the periodic check is a conditional request answered with 304.
        int nm = server.notModified.get();
        autoRefreshTick();
        assertEquals(FakeStore.etag(seedBody), server.lastIfNoneMatch);
        assertEquals(nm + 1, server.notModified.get());

        // The administrator publishes a new app (listed first) and replaces another one with a new version.
        JSONArray next = copy(seedApps);
        JSONArray withNew = new JSONArray().put(appJson(40, "Live Radio", "1.0", 1, 12_582_912L));
        for (int i = 0; i < next.length(); i++) withNew.put(next.get(i));
        JSONObject replaced = withNew.getJSONObject(5);              // "Weather Live"
        replaced.put("version", "7.1.0").put("versionCode", 99).put("size", 23_068_672L)
                .put("apk", "storage/" + replaced.getString("id") + "-aaaaaaaaaa.apk");
        server.body = body(withNew);
        autoRefreshTick();

        assertEquals(APPS.length + 1, adapter().getCount());
        assertEquals((APPS.length + 1) + " apps", ((TextView) activity.findViewById(R.id.count)).getText().toString());
        assertEquals("Live Radio", adapter().getItem(0).name);
        assertEquals(APPS.length + 1, ids().size());
        Catalog.App w = adapter().getItem(5);
        assertEquals("v7.1.0", w.versionLabel());
        assertTrue(w.apkUrl.endsWith("-aaaaaaaaaa.apk"));
        assertTrue("focus stays in the grid", grid().hasFocus());
        assertEquals("the same app stays selected although a card was added before it", focusedId,
                adapter().getItem(grid().getSelectedItemPosition()).id);
        View card = grid().getChildAt(5 - grid().getFirstVisiblePosition());
        assertTrue(((TextView) card.findViewById(R.id.meta)).getText().toString().startsWith("v7.1.0"));
        assertEquals(View.VISIBLE, statusChip().getVisibility());
        assertTrue(statusChip().getText().toString().contains("1 new app"));
        shot("tv-11-new-app-appeared");

        // Unpublished: the card disappears.
        JSONArray fewer = copy(withNew);
        fewer.remove(3);
        server.body = body(fewer);
        autoRefreshTick();
        assertEquals(APPS.length, adapter().getCount());
        assertEquals(APPS.length, ids().size());
    }

    /** 2.2: the administrator reorders the catalogue (and groups it into categories) while the TV app is open. */
    @Test
    @Config(qualifiers = "en-w960dp-h540dp-land-television-xhdpi")
    public void manualOrderReachesAnOpenAppAndKeepsFocus() throws Exception {
        launchWithServer();
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        String focusedId = adapter().getItem(grid().getSelectedItemPosition()).id;

        // New order: reversed, two apps put into a "Streaming" category at the top. No app added or removed.
        JSONArray rev = new JSONArray();
        for (int i = seedApps.length() - 1; i >= 0; i--) rev.put(new JSONObject(seedApps.getJSONObject(i).toString()));
        rev.getJSONObject(0).put("category", "Streaming");
        rev.getJSONObject(1).put("category", "Streaming");
        server.body = new JSONObject().put("categories", new JSONArray().put("Streaming").put("")).put("apps", rev).toString();
        autoRefreshTick();
        assertEquals(APPS.length, adapter().getCount());
        for (int i = 0; i < rev.length(); i++) assertEquals("position " + (i + 1), rev.getJSONObject(i).getString("id"), adapter().getItem(i).id);
        assertEquals("Streaming", adapter().getItem(0).category);
        assertTrue("focus stays in the grid", grid().hasFocus());
        assertEquals("the same app stays selected at its new position", focusedId, adapter().getItem(grid().getSelectedItemPosition()).id);
        assertTrue("a pure reorder is not announced as new apps", statusChip().getVisibility() != View.VISIBLE
                || !statusChip().getText().toString().contains("new app"));
        shot("tv-14-reordered-live");

        // Another reorder, picked up by the Refresh button straight away.
        JSONArray moved = copy(rev);
        JSONObject last = moved.getJSONObject(moved.length() - 1);
        moved.remove(moved.length() - 1);
        JSONArray top = new JSONArray().put(last);
        for (int i = 0; i < moved.length(); i++) top.put(moved.get(i));
        server.body = body(top);
        activity.findViewById(R.id.btn_refresh).requestFocus();
        settle(50);
        assertEquals(R.id.btn_refresh, focused().getId());
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        waitFor("manual refresh", () -> !activity.isRefreshing());
        settle(100);
        assertEquals(last.getString("id"), adapter().getItem(0).id);
        assertTrue(statusChip().getText().toString(), statusChip().getText().toString().contains("Updated"));

        // Search also matches the category; the order inside the results is the manual order.
        key(KeyEvent.KEYCODE_DPAD_RIGHT);                 // Refresh → Search, as on a remote
        assertEquals(R.id.btn_search, focused().getId());
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        EditText search = activity.findViewById(R.id.search);
        search.setText("stream");
        settle(200);
        java.util.List<String> hits = new java.util.ArrayList<>();
        for (int i = 0; i < adapter().getCount(); i++) hits.add(adapter().getItem(i).id);
        assertTrue("both apps of the Streaming category are found: " + hits,
                hits.contains(rev.getJSONObject(0).getString("id")) && hits.contains(rev.getJSONObject(1).getString("id")));
    }

    @Test
    @Config(qualifiers = "en-w960dp-h540dp-land-television-xhdpi")
    public void manualRefreshButton() throws Exception {
        launchWithServer();
        key(KeyEvent.KEYCODE_DPAD_UP);
        while (focused().getId() != R.id.btn_refresh) key(KeyEvent.KEYCODE_DPAD_LEFT);
        View btn = focused();
        shot("tv-12-refresh-button-focus");

        // Up to date (really asked the server: one more request, answered 304).
        int hits = server.hits.get();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        waitFor("manual refresh", () -> !activity.isRefreshing());
        settle(100);
        assertEquals(hits + 1, server.hits.get());
        assertTrue(statusChip().getText().toString().contains("Up to date"));
        assertEquals("focus stays on the button", R.id.btn_refresh, focused().getId());
        shot("tv-13-up-to-date");

        // Presses while a request is running never start a second one in parallel; the icon spins meanwhile.
        server.gate = new CountDownLatch(1);
        hits = server.hits.get();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        waitFor("request reached the server", () -> server.inFlight.get() == 1);
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        assertTrue(activity.isRefreshing());
        assertTrue("icon shows activity", btn.isActivated());
        shot("tv-14-refreshing");
        JSONArray withNew = copy(seedApps).put(appJson(41, "Cinema Plus", "2.0", 3, 52_428_800L));
        server.body = body(withNew);
        server.gate.countDown();
        server.gate = null;
        waitFor("queued refresh", () -> !activity.isRefreshing() && server.hits.get() >= 2 + 0);
        settle(300);
        assertEquals("one request in flight at a time", 1, server.maxInFlight.get());
        assertTrue("the press during the request asks again afterwards, once", server.hits.get() - hits == 2);
        assertEquals(APPS.length + 1, adapter().getCount());
        assertTrue(statusChip().getText().toString(), statusChip().getText().toString().contains("Updated"));
        assertTrue(!btn.isActivated());

        // Server error: helpful message, saved apps stay.
        server.status = 503;
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        waitFor("failed refresh", () -> !activity.isRefreshing());
        settle(100);
        assertTrue(statusChip().getText().toString(), statusChip().getText().toString().startsWith("Couldn't refresh. The store is unavailable right now"));
        assertEquals(APPS.length + 1, adapter().getCount());
        shot("tv-15-refresh-error");

        // No network at all: the saved catalogue is still shown.
        server.stop();
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        waitFor("offline refresh", () -> !activity.isRefreshing());
        settle(100);
        assertTrue(statusChip().getText().toString().contains("Check the internet connection"));
        assertEquals(APPS.length + 1, adapter().getCount());
        server = null;
    }

    @Test
    @Config(qualifiers = "en-w960dp-h540dp-land-television-xhdpi")
    public void refreshesWhenReopenedAndNeverInBackground() throws Exception {
        launchWithServer();
        controller.pause().stop();
        int hits = server.hits.get();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(10));
        Thread.sleep(200);
        assertEquals("no requests while the store is not on screen", hits, server.hits.get());

        server.body = body(copy(seedApps).put(appJson(42, "Fresh App", "1.0", 1, 9_437_184L)));
        controller.restart().start().resume();
        waitFor("refresh on return", () -> server.hits.get() == hits + 1 && !activity.isRefreshing());
        settle(200);
        assertEquals(APPS.length + 1, adapter().getCount());
    }

    @Test
    @Config(qualifiers = "en-w960dp-h540dp-land-television-xhdpi")
    public void refreshDuringActiveDownloadLeavesItAlone() throws Exception {
        launchWithServer();
        key(KeyEvent.KEYCODE_DPAD_RIGHT);
        int chosen = grid().getSelectedItemPosition();
        Catalog.App chosenApp = adapter().getItem(chosen);
        Downloads.Task t = fakeTask(chosen, Downloads.State.DOWNLOADING, (long) (chosenApp.size * 0.42));
        key(KeyEvent.KEYCODE_DPAD_CENTER);
        View overlay = activity.findViewById(R.id.overlay);
        assertEquals(View.VISIBLE, overlay.getVisibility());

        // The app being downloaded gets a new version on the server, and a new app is published.
        JSONArray next = copy(seedApps);
        next.getJSONObject(chosen).put("version", "9.9").put("versionCode", 999)
                .put("apk", "storage/" + chosenApp.id + "-bbbbbbbbbb.apk");
        next.put(appJson(43, "Another App", "1.0", 1, 5_242_880L));
        server.body = body(next);
        autoRefreshTick();

        assertEquals("download screen stays open", View.VISIBLE, overlay.getVisibility());
        assertEquals(R.id.btn_primary, focused().getId());
        assertEquals("Pause", ((TextView) focused()).getText().toString());
        assertTrue("same task keeps running", Downloads.get(app).current() == t && t.state == Downloads.State.DOWNLOADING);
        assertEquals("the running download keeps its own address", chosenApp.apkUrl, t.app.apkUrl);
        assertEquals(APPS.length + 1, adapter().getCount());
        shot("tv-16-refresh-during-download");
    }

    @Test
    @Config(qualifiers = "en-w392dp-h850dp-port-xxhdpi")
    public void phoneRefreshButtonAndSearchFit() throws Exception {
        launchWithServer();
        View btn = activity.findViewById(R.id.btn_refresh);
        assertEquals(View.VISIBLE, btn.getVisibility());
        int hits = server.hits.get();
        btn.performClick();
        waitFor("tap refresh", () -> server.hits.get() == hits + 1 && !activity.isRefreshing());
        settle(100);
        assertTrue(statusChip().getText().toString().contains("Up to date"));
        shot("phone-2-up-to-date");
        activity.findViewById(R.id.btn_search).performClick();
        settle(200);
        shot("phone-3-search-open");
        View field = activity.findViewById(R.id.search), bar = activity.findViewById(R.id.bar), about = activity.findViewById(R.id.btn_about);
        assertTrue("search field and buttons fit on a phone: field " + field.getLeft() + "-" + field.getRight() + " about " + about.getLeft() + "-" + about.getRight() + " bar " + bar.getWidth(),
                field.getWidth() > 0 && about.getRight() <= bar.getWidth() - bar.getPaddingRight());
    }
}
