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

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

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
        try (FileOutputStream out = new FileOutputStream(new File(app.getFilesDir(), "catalog.json"))) {
            out.write(new JSONObject().put("apps", arr).toString().getBytes(StandardCharsets.UTF_8));
        }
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
        assertTrue("top bar button focused, got " + f, f.getId() == R.id.btn_search || f.getId() == R.id.btn_about);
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
}
