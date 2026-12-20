package com.jclicktv.appvault;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Store catalogue: one small JSON document, cached on disk and revalidated with ETag (usually a 304 of a few hundred
 * bytes). Refreshes are cheap enough to run every minute while the store is on screen.
 */
final class Catalog {

    static final String BASE = "https://jclicktv.com/jcappstore/";
    /** Previous store folder (until 2.0.0). Saved links that still point there are moved to BASE. */
    static final String LEGACY_PATH = "/apps1/";
    static final String API = BASE + "?api=apps";
    /** Catalogue address actually requested; tests point it elsewhere so they never touch the live site. */
    static volatile String apiUrl = API;

    static final class App {
        String id, name, version, pkg, apkUrl, logoUrl, fileName, category = "";
        long versionCode = -1, size, updated;

        static App fromJson(JSONObject o) throws JSONException {
            App a = new App();
            a.id = o.getString("id");
            a.name = o.optString("name", "App");
            a.version = o.optString("version", "");
            a.pkg = o.optString("package", "");
            a.category = o.optString("category", "");   // 2.2; the array itself is already in the manual order
            a.versionCode = o.isNull("versionCode") ? -1 : o.optLong("versionCode", -1);
            a.size = o.optLong("size", -1);
            a.updated = o.optLong("updated", 0);
            a.fileName = o.optString("fileName", "app.apk");
            a.apkUrl = resolve(o.getString("apk"));
            a.logoUrl = o.isNull("logo") ? null : resolve(o.optString("logo", null));
            if (a.apkUrl == null) throw new JSONException("Untrusted APK URL");
            return a;
        }

        JSONObject toJson() throws JSONException {
            JSONObject o = new JSONObject();
            o.put("id", id).put("name", name).put("version", version).put("package", pkg)
                    .put("versionCode", versionCode < 0 ? JSONObject.NULL : versionCode).put("size", size)
                    .put("updated", updated).put("fileName", fileName).put("apk", apkUrl)
                    .put("logo", logoUrl == null ? JSONObject.NULL : logoUrl).put("category", category);
            return o;
        }

        String versionLabel() {
            if (version == null || version.isEmpty()) return "";
            return (version.startsWith("v") || version.startsWith("V")) ? version : "v" + version;
        }
    }

    static final class Result {
        /** Fresh list, or null when nothing changed or the request failed. */
        List<App> apps;
        boolean fromNetwork, notModified;
        String error;
    }

    /** Only HTTPS URLs on the store's own host are accepted. */
    static String resolve(String ref) {
        if (ref == null || ref.isEmpty()) return null;
        try {
            URL u = new URL(new URL(BASE), ref);
            String host = u.getHost().toLowerCase(java.util.Locale.ROOT);
            if (!"https".equals(u.getProtocol())) return null;
            if (!host.equals("jclicktv.com") && !host.equals("www.jclicktv.com")) return null;
            if (u.getPath().startsWith(LEGACY_PATH)) {   // e.g. a download that was paused before the store moved
                String rest = u.toString().substring(u.toString().indexOf(LEGACY_PATH) + LEGACY_PATH.length());
                return BASE + rest;
            }
            return u.toString();
        } catch (IOException e) {
            return null;
        }
    }

    static boolean trusted(String url) { return resolve(url) != null && resolve(url).equals(url); }

    private final File cacheFile;
    private final SharedPreferences prefs;

    Catalog(Context c) {
        cacheFile = new File(c.getFilesDir(), "catalog.json");
        prefs = c.getSharedPreferences("catalog", Context.MODE_PRIVATE);
    }

    long lastFetch() { return prefs.getLong("fetched", 0); }

    /** Instant: last good catalogue from disk (or null). */
    List<App> cached() {
        String body = cachedBody();
        if (body == null) return null;
        try {
            return parse(body);
        } catch (JSONException e) {
            return null;
        }
    }

    private String cachedBody() {
        if (!cacheFile.exists()) return null;
        try (InputStream in = new FileInputStream(cacheFile)) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Network refresh (background thread). Always asks the server — never an HTTP cache — but sends the ETag of the
     * saved copy, so an unchanged store costs a 304. A 200 whose body equals the saved copy is reported as not
     * modified too, so the screen is never redrawn for nothing. Calls are serialised: one request at a time.
     */
    synchronized Result fetch(String userAgent) {
        Result r = new Result();
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(apiUrl).openConnection();
            c.setConnectTimeout(10_000);
            c.setReadTimeout(15_000);
            c.setUseCaches(false);
            c.setRequestProperty("User-Agent", userAgent);
            c.setRequestProperty("Accept", "application/json");
            c.setRequestProperty("Cache-Control", "no-cache");
            String etag = prefs.getString("etag", null);
            if (etag != null && cacheFile.exists()) c.setRequestProperty("If-None-Match", etag);
            int code = c.getResponseCode();
            if (code == 304) {
                r.notModified = true;
                r.fromNetwork = true;
                prefs.edit().putLong("fetched", System.currentTimeMillis()).apply();
                return r;
            }
            if (code != 200) {
                r.error = "The store is unavailable right now (HTTP " + code + ").";
                return r;
            }
            String body = new String(readAll(c.getInputStream()), StandardCharsets.UTF_8);
            List<App> apps;
            try {
                apps = parse(body);
            } catch (JSONException e) {
                r.error = "The store website needs to be updated to JC App Store 2.0.";
                return r;
            }
            String etagNow = c.getHeaderField("ETag");
            if (body.equals(cachedBody())) {
                r.notModified = true;
                r.fromNetwork = true;
                prefs.edit().putString("etag", etagNow).putLong("fetched", System.currentTimeMillis()).apply();
                return r;
            }
            File tmp = new File(cacheFile.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            if (!tmp.renameTo(cacheFile)) tmp.delete();
            prefs.edit().putString("etag", etagNow).putLong("fetched", System.currentTimeMillis()).apply();
            r.apps = apps;
            r.fromNetwork = true;
        } catch (IOException e) {
            r.error = "Can't reach the store. Check the internet connection.";
        } finally {
            if (c != null) c.disconnect();
        }
        return r;
    }

    static List<App> parse(String json) throws JSONException {
        JSONArray arr = new JSONObject(json).getJSONArray("apps");
        List<App> out = new ArrayList<>(arr.length());
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < arr.length(); i++) {
            try {
                App a = App.fromJson(arr.getJSONObject(i));
                if (seen.add(a.id)) out.add(a);   // never show the same app twice
            } catch (JSONException ignored) { }
        }
        return out;
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream(16 * 1024);
        byte[] b = new byte[16 * 1024];
        int n;
        long total = 0;
        while ((n = in.read(b)) != -1) {
            total += n;
            if (total > 8 * 1024 * 1024) throw new IOException("Response too large");
            bo.write(b, 0, n);
        }
        return bo.toByteArray();
    }

    /** Fire-and-forget: counts one completed download in the admin statistics (never blocks or fails the install). */
    static void reportDownload(final String id, final String userAgent) {
        if (id == null || !id.matches("[a-f0-9]{24}")) return;
        Thread th = new Thread(() -> {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(BASE + "?api=hit").openConnection();
                c.setConnectTimeout(5000);
                c.setReadTimeout(5000);
                c.setDoOutput(true);
                c.setRequestMethod("POST");
                c.setRequestProperty("User-Agent", userAgent);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                byte[] body = ("id=" + id).getBytes(StandardCharsets.UTF_8);
                c.setFixedLengthStreamingMode(body.length);
                try (OutputStream o = c.getOutputStream()) { o.write(body); }
                c.getResponseCode();
            } catch (IOException | RuntimeException ignored) {
            } finally {
                if (c != null) c.disconnect();
            }
        }, "download-stat");
        th.setDaemon(true);
        th.start();
    }
}
