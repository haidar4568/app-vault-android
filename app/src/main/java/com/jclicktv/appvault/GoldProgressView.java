package com.jclicktv.appvault;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/**
 * Rounded metallic-gold progress bar. The drawn value eases towards the real byte progress (never ahead of it),
 * and the view only animates while it is catching up, so it costs nothing when idle.
 */
public final class GoldProgressView extends View {
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private float target, shown;
    private boolean indeterminate;
    private float phase;
    private int mode; // 0 gold, 1 success, 2 error

    public GoldProgressView(Context c, AttributeSet a) {
        super(c, a);
        track.setColor(0xFF24221F);
        sheen.setColor(0x33FFFFFF);
    }

    public void setProgress(float f, boolean animate) {
        f = Math.max(0f, Math.min(1f, f));
        indeterminate = false;
        target = f;
        if (!animate || f < shown) shown = f;
        postInvalidateOnAnimation();
    }

    public void setIndeterminate(boolean on) {
        if (indeterminate == on) return;
        indeterminate = on;
        postInvalidateOnAnimation();
    }

    public void setMode(int m) {
        if (mode == m) return;
        mode = m;
        updateShader(getWidth());
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { updateShader(w); }

    private void updateShader(int w) {
        if (w <= 0) return;
        int[] colors = mode == 1 ? new int[]{0xFF5E9B6B, 0xFF9FDCAB} : mode == 2 ? new int[]{0xFF7A2E25, 0xFFB5493B}
                : new int[]{0xFFA47A2F, 0xFFE8C977, 0xFFFBEEC0, 0xFFD4A84F};
        fill.setShader(new LinearGradient(0, 0, w, 0, colors, null, Shader.TileMode.CLAMP));
    }

    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), rad = h / 2f;
        r.set(0, 0, w, h);
        c.drawRoundRect(r, rad, rad, track);
        if (indeterminate) {
            phase = (phase + 0.012f) % 1f;
            float seg = w * 0.28f, x = -seg + (w + seg) * phase;
            r.set(Math.max(0, x), 0, Math.min(w, x + seg), h);
            if (r.width() > 0) c.drawRoundRect(r, rad, rad, fill);
            postInvalidateOnAnimation();
            return;
        }
        float d = target - shown;
        if (Math.abs(d) > 0.0005f) {
            shown += d * 0.18f;
            postInvalidateOnAnimation();
        } else {
            shown = target;
        }
        if (shown <= 0) return;
        float fw = Math.max(h, w * shown);
        r.set(0, 0, fw, h);
        c.drawRoundRect(r, rad, rad, fill);
        r.set(rad * 0.6f, h * 0.18f, fw - rad * 0.6f, h * 0.42f);
        if (r.width() > 0) c.drawRoundRect(r, h * 0.12f, h * 0.12f, sheen);
    }
}
