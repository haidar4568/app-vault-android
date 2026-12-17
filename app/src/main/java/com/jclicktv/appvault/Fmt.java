package com.jclicktv.appvault;

import android.content.Context;
import android.os.Build;

import java.util.Locale;

/** Human-readable sizes, speeds and times. */
final class Fmt {
    private Fmt() { }

    static String bytes(long n) {
        if (n < 0) n = 0;
        if (n >= 1073741824L) return String.format(Locale.US, "%.2f GB", n / 1073741824.0);
        if (n >= 104857600L) return String.format(Locale.US, "%.0f MB", n / 1048576.0);
        if (n >= 1048576L) return String.format(Locale.US, "%.1f MB", n / 1048576.0);
        return Math.max(1, Math.round(n / 1024.0)) + " KB";
    }

    static String speed(double bps) {
        if (bps >= 1048576) return String.format(Locale.US, "%.1f MB/s", bps / 1048576.0);
        return Math.max(1, Math.round(bps / 1024.0)) + " KB/s";
    }

    static String eta(long s) {
        if (s < 0) return "";
        if (s < 60) return s + " s left";
        long m = s / 60;
        if (m < 60) return m + " min " + (s % 60) + " s left";
        return (m / 60) + " h " + (m % 60) + " min left";
    }

    static String userAgent(Context c) {
        return "JCAppStore/" + BuildConfig.VERSION_NAME + " (Android " + Build.VERSION.RELEASE + "; " + Build.MODEL + ")";
    }
}
