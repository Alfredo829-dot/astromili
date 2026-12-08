package com.alfredo.astromili;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;

/** Comparador antes/después: desliza la línea con el dedo. */
public class CompareView extends View {
    private Bitmap before, after;
    private float split = 0.5f;
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), txt = new Paint(Paint.ANTI_ALIAS_FLAG), bg = new Paint();
    private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

    public CompareView(Context c) {
        super(c);
        line.setColor(0xFFFFFFFF); line.setStrokeWidth(4f);
        txt.setColor(0xFFFFFFFF); txt.setTextSize(36f); txt.setShadowLayer(6, 0, 0, 0xFF000000); txt.setFakeBoldText(true);
        bg.setColor(0xFF000000);
    }
    public void set(Bitmap before, Bitmap after) { this.before = before; this.after = after; split = before == null ? 0f : 0.5f; invalidate(); }

    private RectF fit(Bitmap b) {
        float vw = getWidth(), vh = getHeight(), s = Math.min(vw / b.getWidth(), vh / b.getHeight());
        float w = b.getWidth() * s, h = b.getHeight() * s;
        return new RectF((vw - w) / 2, (vh - h) / 2, (vw + w) / 2, (vh + h) / 2);
    }

    @Override protected void onDraw(Canvas c) {
        c.drawRect(0, 0, getWidth(), getHeight(), bg);
        if (after == null) return;
        RectF r = fit(after);
        c.drawBitmap(after, null, r, bmpPaint);
        if (before != null) {
            float x = r.left + r.width() * split;
            c.save(); c.clipRect(r.left, r.top, x, r.bottom);
            c.drawBitmap(before, null, r, bmpPaint);
            c.restore();
            c.drawLine(x, r.top, x, r.bottom, line);
            c.drawCircle(x, r.centerY(), 22, line);
            c.drawText("ANTES", r.left + 16, r.top + 48, txt);
            c.drawText("DESPUÉS", r.right - txt.measureText("DESPUÉS") - 16, r.top + 48, txt);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (before == null || after == null) return false;
        RectF r = fit(after);
        split = Math.max(0f, Math.min(1f, (e.getX() - r.left) / r.width()));
        getParent().requestDisallowInterceptTouchEvent(true);
        invalidate(); return true;
    }
}
