package com.jclicktv.appvault;

import android.Manifest;
import android.app.Activity;
import android.app.UiModeManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.ForegroundColorSpan;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * JC App Store — native, remote-first store screen.
 * One focus stop per app; OK downloads; the download / install screen is a full-screen overlay that keeps focus
 * inside itself and hands it back to the same card when it closes.
 */
public final class MainActivity extends Activity implements Downloads.Observer {

    private static final int REQ_INSTALL = 11, REQ_PERMISSION = 12, REQ_NOTIFY = 13;
    private static final String MIME = "application/vnd.android.package-archive";

    private enum Mode { NONE, DOWNLOAD, CONFIRM_CANCEL, READY, PERMISSION, INSTALLED, FAILED, ABOUT }

    // Store screen
    private ViewGroup content;
    private GridView grid;
    private EditText search;
    private View btnSearch, btnAbout, btnRefresh, stateBox, stateSpin;
    private TextView count, stateText, stateBtn, offline;
    // Overlay
    private View overlay, panel, dlProgress;
    private ImageView dlLogo;
    private TextView dlInitial, dlStatus, dlName, dlSub, dlPct, dlBytes, dlRate, dlMsg, btnPrimary, btnSecondary;
    private GoldProgressView dlBar;

    private Catalog catalog;
    private ImageLoader images;
    private Downloads downloads;
    private CardAdapter adapter;
    private SharedPreferences prefs;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    /** Catalogue requests only, so a slow network never delays the installed-apps check on {@link #io}. */
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    /** While the store is on screen it asks the server for changes this often (a 304 when nothing changed). */
    static final long AUTO_REFRESH_MS = 60_000;
    /** Coming back to the store after this long checks for changes straight away. */
    static final long RESUME_REFRESH_MS = 5_000;
    private final Runnable autoRefresh = new Runnable() {
        @Override public void run() {
            refresh(false);
            ui.postDelayed(this, AUTO_REFRESH_MS);
        }
    };
    private boolean manualPending, manualQueued;
    private int carriedChanges = -1;   // new apps found by a request whose result is reported by the queued one
    private long lastCheck;            // SystemClock.elapsedRealtime() of the last catalogue request
    private int failuresInARow;
    private ObjectAnimator refreshSpin;
    private final Map<String, Long> installed = new HashMap<>();
    private List<Catalog.App> all = new ArrayList<>();

    private boolean isTv, loading;
    private String lastFocusedId;
    private View zoomedView;
    private Mode mode = Mode.NONE;
    private Catalog.App overlayApp;          // app shown in INSTALLED / ABOUT modes (no task)
    private boolean installedFromCard;
    private long lastChoose;
    private String ua;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_main);
        prefs = getSharedPreferences("ui", MODE_PRIVATE);
        UiModeManager um = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
        isTv = (um != null && um.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION)
                || getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK);
        ua = Fmt.userAgent(this);
        catalog = new Catalog(this);
        images = new ImageLoader(this, ua);
        downloads = Downloads.get(this);
        lastFocusedId = prefs.getString("focus", null);
        bindViews();
        // Opaque colour instead of the splash bitmap once content is up: cheaper to draw on every frame.
        content.post(() -> getWindow().setBackgroundDrawable(new ColorDrawable(0xFF09090A)));

        List<Catalog.App> cached = catalog.cached();
        if (cached != null && !cached.isEmpty()) setApps(cached);
        else showState(true, getString(R.string.loading), false);
        refresh(false);
        handleIntent(getIntent());
    }

    private void bindViews() {
        content = findViewById(R.id.content);
        grid = findViewById(R.id.grid);
        search = findViewById(R.id.search);
        btnSearch = findViewById(R.id.btn_search);
        btnAbout = findViewById(R.id.btn_about);
        btnRefresh = findViewById(R.id.btn_refresh);
        count = findViewById(R.id.count);
        stateBox = findViewById(R.id.state);
        stateSpin = findViewById(R.id.state_spin);
        stateText = findViewById(R.id.state_text);
        stateBtn = findViewById(R.id.state_btn);
        offline = findViewById(R.id.offline);
        overlay = findViewById(R.id.overlay);
        panel = findViewById(R.id.panel);
        dlProgress = findViewById(R.id.dl_progress);
        dlLogo = findViewById(R.id.dl_logo);
        dlInitial = findViewById(R.id.dl_initial);
        dlStatus = findViewById(R.id.dl_status);
        dlName = findViewById(R.id.dl_name);
        dlSub = findViewById(R.id.dl_sub);
        dlPct = findViewById(R.id.dl_pct);
        dlBytes = findViewById(R.id.dl_bytes);
        dlRate = findViewById(R.id.dl_rate);
        dlMsg = findViewById(R.id.dl_msg);
        dlBar = findViewById(R.id.dl_bar);
        btnPrimary = findViewById(R.id.btn_primary);
        btnSecondary = findViewById(R.id.btn_secondary);
        findViewById(R.id.dl_logo_box).setClipToOutline(true);

        TextView brand = findViewById(R.id.brand);
        SpannableString s = new SpannableString("JC App Store");
        s.setSpan(new ForegroundColorSpan(0xFFE6C477), 3, s.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        brand.setText(s);

        adapter = new CardAdapter(getLayoutInflater(), images, new CardAdapter.Status() {
            @Override public String action(Catalog.App a) { return actionFor(a); }
            @Override public String badge(Catalog.App a) { return badgeFor(a); }
            @Override public boolean zoomed(int position) {
                return grid.hasFocus() && !grid.isInTouchMode() && position == grid.getSelectedItemPosition();
            }
        });
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, pos, id) -> choose(adapter.getItem(pos)));
        grid.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                zoom(v);
                if (pos >= 0 && pos < adapter.getCount()) {
                    lastFocusedId = adapter.getItem(pos).id;
                    prefs.edit().putString("focus", lastFocusedId).apply();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> p) { zoom(null); }
        });
        grid.setOnFocusChangeListener((v, has) -> zoom(has ? grid.getSelectedView() : null));
        grid.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol) { final int w = r - l; grid.post(() -> layoutColumns(w)); }
        });

        btnSearch.setOnClickListener(v -> openSearch());
        btnAbout.setOnClickListener(v -> showAbout());
        btnRefresh.setOnClickListener(v -> refresh(true));
        stateBtn.setOnClickListener(v -> refresh(true));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s1, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s1, int a, int b, int c) { applyFilter(); }
            @Override public void afterTextChanged(Editable e) { }
        });
        search.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE
                    || (ev != null && ev.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                hideKeyboard();
                if (adapter.getCount() > 0) focusGrid(0);
                return true;
            }
            return false;
        });
        search.setOnFocusChangeListener((v, has) -> {
            if (!has && search.getText().length() == 0) search.postDelayed(() -> { if (!search.hasFocus()) closeSearch(false); }, 50);
        });

        btnPrimary.setOnClickListener(v -> onButton(true));
        btnSecondary.setOnClickListener(v -> onButton(false));
        sizePanel();
    }

    /* ======================= catalogue ======================= */

    /**
     * Asks the server for catalogue changes. Automatic checks are silent; a manual refresh (button) spins the icon and
     * reports the result. Only one request runs at a time: Refresh pressed while a check is running sends a new
     * request as soon as that one ends (presses in between collapse into it). Downloads are never touched: they keep
     * their own copy of the app they are fetching.
     */
    private void refresh(boolean manual) {
        if (manual) spinRefresh(true);
        if (loading) {
            if (manual) manualQueued = true;
            return;
        }
        loading = true;
        manualPending = manual;
        lastCheck = SystemClock.elapsedRealtime();
        if (all.isEmpty()) showState(true, getString(R.string.loading), false);
        net.execute(() -> {
            Catalog.Result r = catalog.fetch(ua);
            runOnUiThread(() -> onCatalog(r));
        });
    }

    private void onCatalog(Catalog.Result r) {
        loading = false;
        boolean manual = manualPending;
        manualPending = false;
        if (isFinishing() || isDestroyed()) return;
        int added = 0;
        boolean firstLoad = all.isEmpty();
        if (r.apps != null) {
            Set<String> before = new HashSet<>();
            for (Catalog.App a : all) before.add(a.id);
            for (Catalog.App a : r.apps) if (!before.contains(a.id)) added++;
        }
        if (manualQueued) {           // Refresh was pressed after this request had left: ask again, report once
            manualQueued = false;
            if (r.apps != null) {
                setApps(r.apps);
                carriedChanges = Math.max(0, carriedChanges) + added;
            }
            refresh(true);
            return;
        }
        spinRefresh(false);
        int carried = carriedChanges;
        carriedChanges = -1;
        if (r.apps != null || (r.notModified && carried >= 0)) {
            failuresInARow = 0;
            if (r.apps != null) setApps(r.apps); else refreshInstalled();
            int n = added + Math.max(0, carried);
            if (manual) status(n > 0 ? "Updated · " + n + (n == 1 ? " new app" : " new apps") : "Updated", true);
            else if (n > 0 && !firstLoad) status(n == 1 ? "1 new app" : n + " new apps", false);
        } else if (r.notModified) {
            failuresInARow = 0;
            refreshInstalled();
            if (manual) status("Up to date", true);
        } else if (all.isEmpty()) {
            showState(false, r.error, true);
        } else {
            // Keep showing the saved catalogue. Automatic checks only mention it once, not every minute.
            failuresInARow++;
            if (manual) status("Couldn't refresh. " + r.error, false);
            else if (failuresInARow == 1) status("Offline — showing saved apps", false);
        }
    }

    /** Small, self-hiding message at the bottom of the store (no focus change, no dialog). */
    private void status(String text, boolean ok) {
        offline.setText(ok ? "\u2713  " + text : text);
        offline.setVisibility(View.VISIBLE);
        offline.removeCallbacks(hideStatus);
        offline.postDelayed(hideStatus, ok ? 2500 : 5000);
    }

    private final Runnable hideStatus = () -> offline.setVisibility(View.GONE);

    private void spinRefresh(boolean on) {
        if (on) {
            if (refreshSpin == null) {
                refreshSpin = ObjectAnimator.ofFloat(btnRefresh, View.ROTATION, 0f, 360f);
                refreshSpin.setDuration(850);
                refreshSpin.setRepeatCount(ValueAnimator.INFINITE);
                refreshSpin.setInterpolator(new LinearInterpolator());
            }
            if (!refreshSpin.isStarted()) refreshSpin.start();
            btnRefresh.setActivated(true);
        } else if (refreshSpin != null && refreshSpin.isStarted()) {
            refreshSpin.cancel();
            btnRefresh.animate().rotation(btnRefresh.getRotation() > 180 ? 360f : 0f).setDuration(160)
                    .withEndAction(() -> btnRefresh.setRotation(0f)).start();
            btnRefresh.setActivated(false);
        }
    }

    boolean isRefreshing() { return loading; }

    private void setApps(List<Catalog.App> apps) {
        boolean first = all.isEmpty();
        all = apps;
        count.setText(apps.size() == 1 ? "1 app" : apps.size() + " apps");
        applyFilter();
        refreshInstalled();
        if (first && mode == Mode.NONE && !search.hasFocus()) focusGrid(indexOf(lastFocusedId));
    }

    private void applyFilter() {
        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        List<Catalog.App> shown;
        if (q.isEmpty()) shown = all;
        else {
            shown = new ArrayList<>();
            for (Catalog.App a : all) {
                if (a.name.toLowerCase(Locale.ROOT).contains(q) || a.pkg.toLowerCase(Locale.ROOT).contains(q)
                        || a.category.toLowerCase(Locale.ROOT).contains(q)) shown.add(a);
            }
        }
        boolean hadFocus = grid.hasFocus();
        int oldPos = grid.getSelectedItemPosition();
        adapter.setItems(shown);
        if (all.isEmpty() && !loading) showState(false, "No apps are available yet.", false);
        else if (shown.isEmpty() && !all.isEmpty()) showState(false, "No apps match “" + q + "”", false);
        else if (!all.isEmpty()) stateBox.setVisibility(View.GONE);
        if (hadFocus && !shown.isEmpty()) {
            // Stay on the same app when others are added or removed; if it was removed, stay at the same place.
            int i = indexOf(lastFocusedId);
            if (i < 0) i = Math.max(0, Math.min(oldPos, shown.size() - 1));
            grid.setSelection(i);
        }
    }

    private void refreshInstalled() {
        final List<Catalog.App> apps = all;
        io.execute(() -> {
            Map<String, Long> m = new HashMap<>();
            for (Catalog.App a : apps) if (!a.pkg.isEmpty()) m.put(a.pkg, Downloads.installedVersion(this, a.pkg));
            runOnUiThread(() -> {
                if (!m.equals(installed)) {
                    installed.clear();
                    installed.putAll(m);
                    adapter.notifyDataSetChanged();
                }
            });
        });
    }

    private long installedVersionOf(Catalog.App a) {
        Long v = installed.get(a.pkg);
        return v == null ? -1 : v;
    }

    private String actionFor(Catalog.App a) {
        Downloads.Task t = downloads.current();
        if (t != null && t.app.id.equals(a.id)) {
            if (t.state == Downloads.State.READY) return "Install";
            if (t.active()) return "Downloading";
            if (t.state == Downloads.State.PAUSED) return "Resume";
            if (t.state == Downloads.State.FAILED) return "Retry";
        }
        long iv = installedVersionOf(a);
        if (iv >= 0 && a.versionCode >= 0) return iv >= a.versionCode ? "Installed" : "Update";
        return "Download";
    }

    private String badgeFor(Catalog.App a) {
        long iv = installedVersionOf(a);
        if (iv < 0) return null;
        if (a.versionCode >= 0 && iv < a.versionCode) return "Update";
        return "Installed";
    }

    private int indexOf(String id) {
        if (id == null) return -1;
        List<Catalog.App> items = adapter.items();
        for (int i = 0; i < items.size(); i++) if (items.get(i).id.equals(id)) return i;
        return -1;
    }

    private void showState(boolean spinner, String text, boolean retry) {
        stateBox.setVisibility(View.VISIBLE);
        stateSpin.setVisibility(spinner ? View.VISIBLE : View.GONE);
        stateText.setText(text);
        stateBtn.setVisibility(retry ? View.VISIBLE : View.GONE);
        if (retry && mode == Mode.NONE) stateBtn.requestFocus();
    }

    /* ======================= grid & focus ======================= */

    private void layoutColumns(int widthPx) {
        if (widthPx <= 0) return;
        int pad = grid.getPaddingLeft() + grid.getPaddingRight();
        int gap = getResources().getDimensionPixelSize(R.dimen.grid_gap);
        int min = getResources().getDimensionPixelSize(R.dimen.card_min);
        int cols = (widthPx - pad + gap) / (min + gap);
        cols = Math.max(2, Math.min(isTv ? 6 : 8, cols));
        int colW = (widthPx - pad - gap * (cols - 1)) / cols;
        int cardPad = getResources().getDimensionPixelSize(R.dimen.card_pad);
        grid.setNumColumns(cols);
        adapter.setLogoSize(colW - cardPad * 2);
    }

    private void zoom(View v) {
        if (zoomedView != null && zoomedView != v) zoomedView.animate().scaleX(1f).scaleY(1f).setDuration(110).start();
        zoomedView = null;
        if (v != null && grid.hasFocus() && !grid.isInTouchMode()) {
            v.animate().scaleX(CardAdapter.ZOOM).scaleY(CardAdapter.ZOOM).setDuration(110).start();
            zoomedView = v;
        }
    }

    private void focusGrid(int index) {
        if (adapter.getCount() == 0) return;
        int i = index < 0 || index >= adapter.getCount() ? 0 : index;
        grid.requestFocus();
        grid.setSelection(i);
    }

    private void restoreFocus() {
        if (adapter.getCount() > 0) focusGrid(indexOf(lastFocusedId));
        else if (stateBtn.getVisibility() == View.VISIBLE) stateBtn.requestFocus();
        else btnSearch.requestFocus();
    }

    /* ======================= search ======================= */

    private void openSearch() {
        search.setVisibility(View.VISIBLE);
        btnSearch.setVisibility(View.GONE);
        if (getResources().getConfiguration().screenWidthDp < 600) {
            // Phones: the field takes the free space of the bar (the app count and Refresh step aside meanwhile).
            btnRefresh.setVisibility(View.GONE);
            count.setVisibility(View.GONE);
            android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) search.getLayoutParams();
            lp.width = 0;
            lp.weight = 1;
            lp.leftMargin = Math.round(10 * getResources().getDisplayMetrics().density);
            search.setLayoutParams(lp);
        }
        grid.setNextFocusUpId(R.id.search);
        search.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) search.postDelayed(() -> imm.showSoftInput(search, 0), 60);
    }

    private void closeSearch(boolean clear) {
        if (clear) search.setText("");
        hideKeyboard();
        if (search.getText().length() == 0) {
            boolean had = search.hasFocus();
            search.setVisibility(View.GONE);
            btnSearch.setVisibility(View.VISIBLE);
            btnRefresh.setVisibility(View.VISIBLE);
            count.setVisibility(View.VISIBLE);
            grid.setNextFocusUpId(R.id.btn_search);
            if (had) btnSearch.requestFocus();
        }
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(search.getWindowToken(), 0);
    }

    /* ======================= choosing an app ======================= */

    private void choose(Catalog.App a) {
        long now = SystemClock.uptimeMillis();
        if (now - lastChoose < 600) return;              // ignore double OK / double tap
        lastChoose = now;
        lastFocusedId = a.id;
        Downloads.Task t = downloads.current();
        if (t != null && t.active() && !t.app.id.equals(a.id)) {
            showTask(t);
            dlMsg.setText("Please wait for this download to finish (or cancel it) before starting another.");
            dlMsg.setVisibility(View.VISIBLE);
            return;
        }
        boolean ownTask = t != null && t.app.id.equals(a.id);
        long iv = installedVersionOf(a);
        if (!ownTask && iv >= 0 && a.versionCode >= 0 && iv >= a.versionCode) {
            overlayApp = a;
            installedFromCard = true;
            setMode(Mode.INSTALLED);
            return;
        }
        startDownload(a);
    }

    private void startDownload(Catalog.App a) {
        askNotificationPermissionOnce();
        Downloads.Task t = downloads.start(a);
        showTask(t);
    }

    private void askNotificationPermissionOnce() {
        if (isTv || Build.VERSION.SDK_INT < 33 || prefs.getBoolean("askedNotify", false)) return;
        prefs.edit().putBoolean("askedNotify", true).apply();
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
        }
    }

    private void showTask(Downloads.Task t) {
        switch (t.state) {
            case READY: setMode(Mode.READY); break;
            case FAILED: setMode(Mode.FAILED); break;
            case CANCELLED: closeOverlay(); break;
            default: setMode(Mode.DOWNLOAD);
        }
    }

    @Override public void onTask(Downloads.Task t) {
        adapter.notifyDataSetChanged();   // cheap: only visible cards rebind
        if (mode == Mode.NONE || mode == Mode.ABOUT || mode == Mode.INSTALLED && overlayApp != null && installedFromCard) return;
        if (t.state == Downloads.State.CANCELLED) { closeOverlay(); return; }
        Mode want = t.state == Downloads.State.READY ? Mode.READY : t.state == Downloads.State.FAILED ? Mode.FAILED : Mode.DOWNLOAD;
        if (mode == Mode.CONFIRM_CANCEL && want == Mode.DOWNLOAD) { render(); return; }
        if (mode == Mode.PERMISSION || mode == Mode.INSTALLED) return;
        if (want != mode) setMode(want);
        else render();
    }

    /* ======================= overlay ======================= */

    private void setMode(Mode m) {
        boolean changed = m != mode;
        mode = m;
        boolean wasHidden = overlay.getVisibility() != View.VISIBLE;
        if (wasHidden) {
            overlay.setVisibility(View.VISIBLE);
            overlay.setAlpha(0f);
            overlay.animate().alpha(1f).setDuration(130).start();
            bindOverlayApp();
        }
        render();
        if (changed || wasHidden) {
            TextView target = btnPrimary.getVisibility() == View.VISIBLE ? btnPrimary : btnSecondary;
            target.requestFocus();
        }
        content.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
    }

    private void closeOverlay() {
        if (overlay.getVisibility() != View.VISIBLE) { mode = Mode.NONE; return; }
        mode = Mode.NONE;
        overlayApp = null;
        installedFromCard = false;
        overlay.animate().alpha(0f).setDuration(110).withEndAction(() -> {
            if (mode == Mode.NONE) overlay.setVisibility(View.GONE);
        }).start();
        content.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        restoreFocus();
        adapter.notifyDataSetChanged();
    }

    private Catalog.App appForOverlay() {
        if (overlayApp != null) return overlayApp;
        Downloads.Task t = downloads.current();
        return t != null ? t.app : null;
    }

    private void bindOverlayApp() {
        Catalog.App a = appForOverlay();
        int size = getResources().getDimensionPixelSize(R.dimen.dl_logo);
        if (mode == Mode.ABOUT || a == null) {
            dlLogo.setImageResource(R.drawable.logo_mark);
            dlLogo.setTag(R.id.tag_logo, null);
            dlInitial.setText("");
            return;
        }
        dlInitial.setText(a.name.isEmpty() ? "" : a.name.substring(0, 1).toUpperCase(Locale.ROOT));
        if (a.logoUrl != null) {
            Bitmap b = images.peek(a.logoUrl, size);
            if (b == null) b = images.peek(a.logoUrl, adapter.logoSize());
            float corner = 24 * getResources().getDisplayMetrics().density / size;   // matches bg_logo's 24dp corners
            images.load(a.logoUrl, dlLogo, size, corner);
            if (b != null && dlLogo.getDrawable() == null) dlLogo.setImageDrawable(new RoundedArt(b, corner));
        } else {
            dlLogo.setImageDrawable(null);
            dlLogo.setTag(R.id.tag_logo, null);
        }
    }

    private void render() {
        Downloads.Task t = downloads.current();
        Catalog.App a = appForOverlay();
        dlMsg.setVisibility(View.GONE);
        dlProgress.setVisibility(View.VISIBLE);
        dlBar.setMode(0);
        if (a != null) {
            dlName.setText(a.name);
            String v = a.versionLabel();
            dlSub.setText(v.isEmpty() ? Fmt.bytes(a.size) : v + "  ·  " + Fmt.bytes(a.size));
        }
        switch (mode) {
            case DOWNLOAD:
            case CONFIRM_CANCEL: {
                if (t == null) { closeOverlay(); return; }
                renderProgress(t);
                if (mode == Mode.CONFIRM_CANCEL) {
                    dlStatus.setText("Cancel download?");
                    message("The downloaded part of " + t.app.name + " will be deleted.");
                    buttons("Keep downloading", "Cancel download");
                } else {
                    boolean canPause = t.resumable && (t.state == Downloads.State.DOWNLOADING || t.state == Downloads.State.RETRYING);
                    if (t.state == Downloads.State.PAUSED) buttons("Resume", "Cancel");
                    else buttons(canPause ? "Pause" : null, t.state == Downloads.State.VERIFYING ? null : "Cancel");
                }
                break;
            }
            case READY: {
                if (t == null) { closeOverlay(); return; }
                dlStatus.setText("Ready to install");
                dlPct.setText("100%");
                dlBar.setProgress(1f, false);
                dlBytes.setText(Fmt.bytes(t.total > 0 ? t.total : t.file.length()));
                dlRate.setText("Download complete · verified");
                long free = downloads.freeBytes();
                if (free >= 0 && free < t.file.length() + 60L * 1024 * 1024) {
                    message("Storage is low (" + Fmt.bytes(free) + " free). If installation fails, free up some space and try again.");
                }
                buttons("Install", "Not now");
                break;
            }
            case PERMISSION:
                dlStatus.setText("Permission needed");
                dlProgress.setVisibility(View.GONE);
                message("Android needs your permission before JC App Store can install apps.\n\n"
                        + "Select Open settings, turn on “Allow from this source”, then press Back to return here.");
                buttons("Open settings", "Cancel");
                break;
            case INSTALLED: {
                dlStatus.setText("Installed");
                dlProgress.setVisibility(View.GONE);
                Catalog.App app = a;
                boolean canOpen = app != null && launchIntent(app.pkg) != null;
                message((app != null ? app.name : "The app") + " is installed" + (canOpen ? " and ready to open." : "."));
                buttons(canOpen ? "Open" : null, installedFromCard ? "Reinstall" : "Done");
                if (!canOpen && !installedFromCard) buttons("Done", null);
                break;
            }
            case FAILED: {
                if (t == null) { closeOverlay(); return; }
                renderProgress(t);
                if (t.total > 0) dlBar.setProgress((float) t.done / t.total, false);   // show where it stopped, no easing
                dlBar.setMode(2);
                dlStatus.setText(t.failure == HttpDownloader.Failure.STORAGE ? "Not enough storage" : "Download failed");
                dlRate.setText(t.done > 0 && t.failure != HttpDownloader.Failure.SIZE_MISMATCH ? "Progress saved" : "");
                message(t.error != null ? t.error : "Something went wrong.");
                buttons(t.failure == HttpDownloader.Failure.NOT_FOUND ? "Refresh store" : "Try again", "Close");
                break;
            }
            case ABOUT:
                dlStatus.setText("About");
                dlName.setText(getString(R.string.app_name));
                dlSub.setText("Version " + BuildConfig.VERSION_NAME);
                dlProgress.setVisibility(View.GONE);
                message("Apps for Android TV, Google TV and Android phones.\njclicktv.com/jcappstore");
                buttons("Close", null);
                break;
            default:
        }
    }

    private void renderProgress(Downloads.Task t) {
        float f = t.total > 0 ? Math.max(0f, Math.min(1f, (float) t.done / t.total)) : 0f;
        boolean unknown = t.total <= 0 || (t.state == Downloads.State.CONNECTING && t.done == 0);
        if (unknown) dlBar.setIndeterminate(true);
        else dlBar.setProgress(f, true);
        dlPct.setText(t.total > 0 ? (int) Math.floor(f * 100) + "%" : "—");
        dlBytes.setText(Fmt.bytes(t.done) + (t.total > 0 ? " of " + Fmt.bytes(t.total) : ""));
        switch (t.state) {
            case CONNECTING: dlStatus.setText("Connecting"); dlRate.setText("Contacting server…"); break;
            case DOWNLOADING: {
                dlStatus.setText("Downloading");
                String eta = Fmt.eta(t.etaSeconds());
                dlRate.setText(t.speed > 0 ? Fmt.speed(t.speed) + (eta.isEmpty() ? "" : "  ·  " + eta) : "Measuring speed…");
                break;
            }
            case RETRYING: dlStatus.setText("Reconnecting"); dlRate.setText(t.note != null ? t.note : "Reconnecting…"); break;
            case PAUSED: dlStatus.setText("Paused"); dlRate.setText("Paused"); break;
            case VERIFYING: dlStatus.setText("Verifying"); dlRate.setText("Checking the downloaded file…"); dlBar.setProgress(1f, true); break;
            default:
        }
    }

    private void message(String m) {
        dlMsg.setText(m);
        dlMsg.setVisibility(View.VISIBLE);
    }

    private void buttons(String primary, String secondary) {
        btnPrimary.setVisibility(primary == null ? View.GONE : View.VISIBLE);
        btnSecondary.setVisibility(secondary == null ? View.GONE : View.VISIBLE);
        if (primary != null) btnPrimary.setText(primary);
        if (secondary != null) btnSecondary.setText(secondary);
        if (!btnPrimary.isShown() && !btnSecondary.isShown()) return;
        View f = getCurrentFocus();
        if (f != btnPrimary && f != btnSecondary || f != null && f.getVisibility() != View.VISIBLE) {
            (primary != null ? btnPrimary : btnSecondary).requestFocus();
        }
    }

    private void onButton(boolean primary) {
        Downloads.Task t = downloads.current();
        switch (mode) {
            case DOWNLOAD:
                if (t == null) { closeOverlay(); return; }
                if (primary) {
                    if (t.state == Downloads.State.PAUSED) downloads.resume();
                    else downloads.pause();
                } else {
                    setMode(Mode.CONFIRM_CANCEL);
                }
                break;
            case CONFIRM_CANCEL:
                if (primary) { setMode(Mode.DOWNLOAD); btnSecondary.requestFocus(); }
                else downloads.cancel();
                break;
            case READY:
                if (primary) install(t);
                else closeOverlay();
                break;
            case PERMISSION:
                if (primary) openInstallPermission();
                else closeOverlay();
                break;
            case INSTALLED: {
                Catalog.App a = appForOverlay();
                if (primary && "Open".contentEquals(btnPrimary.getText()) && a != null) {
                    Intent li = launchIntent(a.pkg);
                    closeOverlay();
                    if (li != null) try { startActivity(li); } catch (ActivityNotFoundException ignored) { }
                } else if (!primary && installedFromCard && a != null) {
                    overlayApp = null;
                    installedFromCard = false;
                    startDownload(a);
                } else {
                    closeOverlay();
                }
                break;
            }
            case FAILED:
                if (primary && t != null) {
                    if (t.failure == HttpDownloader.Failure.NOT_FOUND) {
                        downloads.clear(true);
                        closeOverlay();
                        refresh(false);
                    } else {
                        Catalog.App fresh = findApp(t.app.id);
                        if (fresh != null && !fresh.apkUrl.equals(t.app.apkUrl)) { downloads.clear(true); startDownload(fresh); }
                        else { downloads.resume(); setMode(Mode.DOWNLOAD); }
                    }
                } else {
                    closeOverlay();
                }
                break;
            default:
                closeOverlay();
        }
    }

    private Catalog.App findApp(String id) {
        for (Catalog.App a : all) if (a.id.equals(id)) return a;
        return null;
    }

    private void showAbout() {
        overlayApp = null;
        setMode(Mode.ABOUT);
        bindOverlayApp();
    }

    private void sizePanel() {
        int max = getResources().getDimensionPixelSize(R.dimen.panel_max);
        int w = getResources().getDisplayMetrics().widthPixels - Math.round(32 * getResources().getDisplayMetrics().density);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) panel.getLayoutParams();
        lp.width = Math.min(max, w);
        panel.setLayoutParams(lp);
    }

    /* ======================= installation ======================= */

    private void install(Downloads.Task t) {
        if (t == null || t.state != Downloads.State.READY || !t.file.exists()) { closeOverlay(); return; }
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            prefs.edit().putBoolean("awaitPermission", true).apply();
            setMode(Mode.PERMISSION);
            return;
        }
        Uri uri = Build.VERSION.SDK_INT >= 24 ? ApkProvider.uriFor(t.file) : Uri.fromFile(t.file);
        Intent i = new Intent(Intent.ACTION_INSTALL_PACKAGE)
                .setDataAndType(uri, MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(Intent.EXTRA_RETURN_RESULT, true)
                .putExtra(Intent.EXTRA_INSTALLER_PACKAGE_NAME, getPackageName());
        try {
            startActivityForResult(i, REQ_INSTALL);
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, MIME).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            } catch (ActivityNotFoundException e2) {
                message("This device does not have an Android package installer.");
            }
        }
    }

    private void openInstallPermission() {
        Intent[] tries = Build.VERSION.SDK_INT >= 26
                ? new Intent[]{new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())),
                new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES), new Intent(Settings.ACTION_SECURITY_SETTINGS)}
                : new Intent[]{new Intent(Settings.ACTION_SECURITY_SETTINGS)};
        for (Intent i : tries) {
            try {
                startActivityForResult(i, REQ_PERMISSION);
                return;
            } catch (ActivityNotFoundException ignored) { }
        }
        message("Open Settings › Device Preferences › Security & restrictions › Unknown sources, and allow JC App Store. Then come back and choose Install.");
    }

    /** After returning from the installer or the permission screen. */
    private void afterExternal(boolean fromInstaller, int resultCode) {
        Downloads.Task t = downloads.current();
        if (t == null) return;
        if (t.state == Downloads.State.READY && t.archivePackage != null) {
            long iv = Downloads.installedVersion(this, t.archivePackage);
            if (iv >= 0 && iv == t.archiveVersionCode) {
                overlayApp = t.app;
                installedFromCard = false;
                downloads.clear(true);            // free the space taken by the APK
                refreshInstalled();
                if (overlay.getVisibility() != View.VISIBLE) setMode(Mode.INSTALLED);
                else { mode = Mode.NONE; setMode(Mode.INSTALLED); }
                return;
            }
        }
        if (fromInstaller && t.state == Downloads.State.READY) {
            setMode(Mode.READY);
            if (resultCode == RESULT_FIRST_USER) {
                message("Installation did not complete. If an older copy of this app signed with a different key is installed, uninstall it first, then choose Install again.");
            }
        }
    }

    private Intent launchIntent(String pkg) {
        if (pkg == null || pkg.isEmpty()) return null;
        PackageManager pm = getPackageManager();
        Intent i = isTv ? pm.getLeanbackLaunchIntentForPackage(pkg) : null;
        if (i == null) i = pm.getLaunchIntentForPackage(pkg);
        if (i == null && !isTv) i = pm.getLeanbackLaunchIntentForPackage(pkg);
        return i;
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == REQ_INSTALL) afterExternal(true, result);
        else if (req == REQ_PERMISSION) checkPermissionReturn();
    }

    private void checkPermissionReturn() {
        if (!prefs.getBoolean("awaitPermission", false)) return;
        Downloads.Task t = downloads.current();
        if (t == null || t.state != Downloads.State.READY) { prefs.edit().remove("awaitPermission").apply(); return; }
        if (Build.VERSION.SDK_INT < 26 || getPackageManager().canRequestPackageInstalls()) {
            prefs.edit().remove("awaitPermission").apply();
            mode = Mode.READY;
            if (overlay.getVisibility() != View.VISIBLE) setMode(Mode.READY);
            install(t);
        } else if (mode != Mode.PERMISSION) {
            setMode(Mode.PERMISSION);
        } else {
            message("Installing apps is still not allowed for JC App Store. Select Open settings and turn on “Allow from this source”.");
        }
    }

    /* ======================= lifecycle & keys ======================= */

    @Override protected void onStart() {
        super.onStart();
        downloads.uiVisible = true;
        downloads.addObserver(this);
        Downloads.Task t = downloads.current();
        if (t != null && mode != Mode.NONE && mode != Mode.ABOUT && mode != Mode.INSTALLED) showTask(t);
        // Back in the store: check for new and updated apps now, then every minute while it stays on screen.
        if (lastCheck == 0 || SystemClock.elapsedRealtime() - lastCheck > RESUME_REFRESH_MS) refresh(false);
        ui.removeCallbacks(autoRefresh);
        ui.postDelayed(autoRefresh, AUTO_REFRESH_MS);
    }

    @Override protected void onResume() {
        super.onResume();
        refreshInstalled();
        checkPermissionReturn();
        if (mode == Mode.READY) afterExternal(false, RESULT_CANCELED);
    }

    @Override protected void onStop() {
        downloads.uiVisible = false;
        downloads.removeObserver(this);
        ui.removeCallbacks(autoRefresh);   // no background requests while the store is not visible
        super.onStop();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent i) {
        Downloads.Task t = downloads.current();
        if (t == null) return;
        boolean resumeFlow = prefs.getBoolean("awaitPermission", false) && t.state == Downloads.State.READY;
        boolean fromNotification = i != null && (i.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0 && !Intent.ACTION_MAIN.equals(i.getAction());
        if (t.active() || resumeFlow || fromNotification && t.state == Downloads.State.READY) {
            lastFocusedId = t.app.id;
            showTask(t);
        }
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        sizePanel();
        grid.post(() -> layoutColumns(grid.getWidth()));
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        // Game-pad style remotes: A = OK, B = Back.
        int code = e.getKeyCode();
        if (code == KeyEvent.KEYCODE_BUTTON_A) e = new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), KeyEvent.KEYCODE_DPAD_CENTER, e.getRepeatCount(), e.getMetaState());
        else if (code == KeyEvent.KEYCODE_BUTTON_B) e = new KeyEvent(e.getDownTime(), e.getEventTime(), e.getAction(), KeyEvent.KEYCODE_BACK, e.getRepeatCount(), e.getMetaState());
        // Media play/pause toggles the running download.
        if (code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && e.getAction() == KeyEvent.ACTION_UP && mode == Mode.DOWNLOAD && btnPrimary.getVisibility() == View.VISIBLE) {
            onButton(true);
            return true;
        }
        // From the search field, Down always goes to the first result.
        if (code == KeyEvent.KEYCODE_DPAD_DOWN && e.getAction() == KeyEvent.ACTION_DOWN && search.hasFocus() && adapter.getCount() > 0) {
            hideKeyboard();
            focusGrid(indexOf(lastFocusedId));
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        Downloads.Task t = downloads.current();
        switch (mode) {
            case DOWNLOAD:
                if (t != null && t.active()) { setMode(Mode.CONFIRM_CANCEL); return; }
                closeOverlay();
                return;
            case CONFIRM_CANCEL:
                setMode(Mode.DOWNLOAD);
                return;
            case NONE:
                break;
            default:
                closeOverlay();
                return;
        }
        if (search.getVisibility() == View.VISIBLE) {
            if (search.getText().length() > 0) { search.setText(""); if (search.hasFocus()) return; focusGrid(indexOf(lastFocusedId)); return; }
            closeSearch(true);
            return;
        }
        super.onBackPressed();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        if (refreshSpin != null) refreshSpin.cancel();
        io.shutdownNow();
        net.shutdownNow();
        super.onDestroy();
    }
}
