package com.jclicktv.appvault;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import android.app.Application;

import org.json.JSONObject;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

import java.io.File;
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
}
