package com.jclicktv.appvault;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

/** The store lives at https://jclicktv.com/jcappstore/; links saved while it was at /apps1/ are moved there. */
@RunWith(RobolectricTestRunner.class)   // real org.json
public class CatalogUrlTest {

    @Test
    public void baseAndApiPointAtNewFolder() {
        assertEquals("https://jclicktv.com/jcappstore/", Catalog.BASE);
        assertEquals("https://jclicktv.com/jcappstore/?api=apps", Catalog.API);
    }

    @Test
    public void relativeLinksFromTheApiResolveUnderTheNewFolder() {
        assertEquals("https://jclicktv.com/jcappstore/storage/0123456789abcdef01234567-0123456789.apk",
                Catalog.resolve("storage/0123456789abcdef01234567-0123456789.apk"));
        assertEquals("https://jclicktv.com/jcappstore/?download=0123456789abcdef01234567",
                Catalog.resolve("?download=0123456789abcdef01234567"));
        assertEquals("https://jclicktv.com/jcappstore/storage/a.png", Catalog.resolve("/jcappstore/storage/a.png"));
    }

    @Test
    public void linksSavedUnderTheOldFolderMoveToTheNewOne() {
        assertEquals("https://jclicktv.com/jcappstore/storage/0123456789abcdef01234567-0123456789.apk",
                Catalog.resolve("https://jclicktv.com/apps1/storage/0123456789abcdef01234567-0123456789.apk"));
        assertEquals("https://jclicktv.com/jcappstore/?download=0123456789abcdef01234567",
                Catalog.resolve("https://www.jclicktv.com/apps1/?download=0123456789abcdef01234567"));
        assertEquals("https://jclicktv.com/jcappstore/storage/x.apk", Catalog.resolve("/apps1/storage/x.apk"));
    }

    @Test
    public void downloadSavedByVersion200IsRestoredWithTheNewAddress() throws Exception {
        // What Downloads persisted in 2.0.0 (App.toJson writes absolute URLs).
        org.json.JSONObject saved = new org.json.JSONObject()
                .put("id", "0123456789abcdef01234567").put("name", "Tubio").put("version", "1.0.5").put("size", 467857)
                .put("apk", "https://jclicktv.com/apps1/storage/0123456789abcdef01234567-0123456789.apk")
                .put("logo", "https://jclicktv.com/apps1/storage/0123456789abcdef01234567-abcdef0123.png");
        Catalog.App a = Catalog.App.fromJson(saved);
        assertEquals("https://jclicktv.com/jcappstore/storage/0123456789abcdef01234567-0123456789.apk", a.apkUrl);
        assertEquals("https://jclicktv.com/jcappstore/storage/0123456789abcdef01234567-abcdef0123.png", a.logoUrl);
        // Equal to what the new catalogue gives, so the paused download is resumed instead of restarted.
        assertEquals(Catalog.resolve("storage/0123456789abcdef01234567-0123456789.apk"), a.apkUrl);
    }

    @Test
    public void untrustedLinksAreRejected() {
        assertNull(Catalog.resolve("http://jclicktv.com/jcappstore/storage/x.apk"));
        assertNull(Catalog.resolve("https://example.com/jcappstore/storage/x.apk"));
        assertNull(Catalog.resolve("https://jclicktv.com.example.com/apps1/x.apk"));
        assertNull(Catalog.resolve(""));
    }
}
