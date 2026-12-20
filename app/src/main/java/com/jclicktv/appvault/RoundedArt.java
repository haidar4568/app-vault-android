package com.jclicktv.appvault;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * App artwork drawn "cover" style (fills the box, keeps the aspect ratio, centred) with the tile's exact rounded
 * corners. The rounding is part of the drawing itself, so it is identical on every device and renderer, including
 * software-rendered views on low-power TV boxes where outline clipping does not apply.
 */
final class RoundedArt extends Drawable {
    private final Bitmap bitmap;
    private final float radiusFraction;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Matrix matrix = new Matrix();
    private final RectF rect = new RectF();
    private float radius;

    /** @param radiusFraction corner radius as a fraction of the shorter side (the store uses 0.22). */
    RoundedArt(Bitmap bitmap, float radiusFraction) {
        this.bitmap = bitmap;
        this.radiusFraction = radiusFraction;
        paint.setShader(new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
    }

    Bitmap bitmap() { return bitmap; }

    @Override protected void onBoundsChange(Rect b) {
        super.onBoundsChange(b);
        rect.set(b);
        radius = Math.min(b.width(), b.height()) * radiusFraction;
        float bw = bitmap.getWidth(), bh = bitmap.getHeight();
        if (bw <= 0 || bh <= 0 || b.isEmpty()) return;
        float s = Math.max(b.width() / bw, b.height() / bh);           // cover
        matrix.setScale(s, s);
        matrix.postTranslate(b.left + (b.width() - bw * s) / 2f, b.top + (b.height() - bh * s) / 2f);
        paint.getShader().setLocalMatrix(matrix);
    }

    @Override public void draw(Canvas canvas) {
        if (!rect.isEmpty()) canvas.drawRoundRect(rect, radius, radius, paint);
    }

    @Override public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override public int getAlpha() { return paint.getAlpha(); }

    @Override public void setColorFilter(ColorFilter cf) {
        paint.setColorFilter(cf);
        invalidateSelf();
    }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
