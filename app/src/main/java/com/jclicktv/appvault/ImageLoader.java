package com.jclicktv.appvault;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.widget.ImageView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Tiny logo loader: memory LRU + permanent disk cache (logo file names are unique per upload, so a URL never changes
 * content), decoded down-sampled to the size actually displayed to keep memory low on TV boxes.
 */
final class ImageLoader {
    private final LruCache<String, Bitmap> mem;
    private final File dir;
    private final ExecutorService pool = Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "logo");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String userAgent;

    ImageLoader(Context c, String userAgent) {
        this.userAgent = userAgent;
        int max = (int) Math.min(Runtime.getRuntime().maxMemory() / 8, 48L * 1024 * 1024);
        mem = new LruCache<String, Bitmap>(max) {
            @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
        };
        dir = new File(c.getCacheDir(), "logos");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        pool.execute(this::trimDisk);
    }

    /**
     * Shows the logo cover-style with rounded corners ({@code corner} = radius / side). A logo already in memory is
     * set at once, so redrawing the grid after a catalogue refresh never flashes or reloads anything.
     */
    void load(String url, ImageView view, int sizePx, float corner) {
        String key = url + "@" + sizePx;
        Bitmap b = mem.get(key);
        if (b != null) {
            Object cur = view.getDrawable();
            boolean same = key.equals(view.getTag(R.id.tag_logo)) && cur instanceof RoundedArt && ((RoundedArt) cur).bitmap() == b;
            view.setTag(R.id.tag_logo, key);
            if (!same) view.setImageDrawable(new RoundedArt(b, corner));
            return;
        }
        view.setTag(R.id.tag_logo, key);
        view.setImageDrawable(null);
        pool.execute(() -> {
            Bitmap bmp = fetch(url, sizePx);
            if (bmp == null) return;
            mem.put(key, bmp);
            main.post(() -> {
                if (key.equals(view.getTag(R.id.tag_logo))) {
                    view.setImageDrawable(new RoundedArt(bmp, corner));
                    view.setAlpha(0f);
                    view.animate().alpha(1f).setDuration(140).start();
                }
            });
        });
    }

    /** Synchronous cached lookup for the download screen (no network). */
    Bitmap peek(String url, int sizePx) { return url == null ? null : mem.get(url + "@" + sizePx); }

    private Bitmap fetch(String url, int sizePx) {
        File f = new File(dir, hash(url));
        if (!f.exists()) {
            if (!Catalog.trusted(url)) return null;
            HttpURLConnection c = null;
            File tmp = new File(f.getPath() + ".part");
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10_000);
                c.setReadTimeout(15_000);
                c.setRequestProperty("User-Agent", userAgent);
                if (c.getResponseCode() != 200) return null;
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[32 * 1024];
                    int n;
                    long total = 0;
                    while ((n = in.read(buf)) != -1) {
                        total += n;
                        if (total > 10 * 1024 * 1024) throw new IOException("logo too large");
                        out.write(buf, 0, n);
                    }
                }
                if (!tmp.renameTo(f)) return null;
            } catch (IOException e) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                return null;
            } finally {
                if (c != null) c.disconnect();
            }
        } else {
            //noinspection ResultOfMethodCallIgnored
            f.setLastModified(System.currentTimeMillis());
        }
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        if (o.outWidth <= 0) { //noinspection ResultOfMethodCallIgnored
            f.delete(); return null; }
        int sample = 1;
        while (Math.min(o.outWidth, o.outHeight) / (sample * 2) >= sizePx) sample *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        Bitmap raw = BitmapFactory.decodeFile(f.getPath(), o);
        if (raw == null) return null;
        int target = Math.min(sizePx, Math.max(raw.getWidth(), raw.getHeight()));
        if (raw.getWidth() > target * 1.15f || raw.getHeight() > target * 1.15f) {
            float s = target / (float) Math.max(raw.getWidth(), raw.getHeight());
            Bitmap scaled = Bitmap.createScaledBitmap(raw, Math.max(1, Math.round(raw.getWidth() * s)), Math.max(1, Math.round(raw.getHeight() * s)), true);
            if (scaled != raw) raw.recycle();
            raw = scaled;
        }
        raw.prepareToDraw();
        return raw;
    }

    private void trimDisk() {
        File[] files = dir.listFiles();
        if (files == null || files.length <= 300) return;
        Arrays.sort(files, new Comparator<File>() {
            @Override public int compare(File a, File b) { return Long.compare(a.lastModified(), b.lastModified()); }
        });
        for (int i = 0; i < files.length - 300; i++) //noinspection ResultOfMethodCallIgnored
            files[i].delete();
    }

    static String hash(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }
}
