package com.imoucloud.studio;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;

/**
 * Clean 24-hour interactive timeline scrubber with clustered event dots underneath the bar
 * (never obstructing the recording coverage strip).
 */
public final class TimelineBarView extends View {
    public interface OnScrubListener {
        void onMinuteSelected(int minuteOfDay);
    }

    private final boolean[] coveredSlots = new boolean[48];
    private final boolean[] eventBuckets = new boolean[144];
    private int selectedMinute = 12 * 60;
    private OnScrubListener listener;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint covPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint needlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    public TimelineBarView(Context ctx) {
        super(ctx);
        bgPaint.setColor(Color.parseColor("#E2E8F0"));
        covPaint.setColor(Color.parseColor("#2563EB"));
        gridPaint.setColor(Color.parseColor("#4464748B"));
        gridPaint.setStrokeWidth(dp(1f));
        dotPaint.setColor(Color.parseColor("#EF4444"));
        needlePaint.setColor(Color.parseColor("#EA580C"));
    }

    public void setAccentColor(int color) {
        needlePaint.setColor(color);
        invalidate();
    }

    public void setCoveredSlots(boolean[] slots48) {
        for (int i = 0; i < 48; i++) {
            coveredSlots[i] = slots48 != null && i < slots48.length && slots48[i];
        }
        invalidate();
    }

    public void setSelectedMinute(int min) {
        selectedMinute = Math.max(0, Math.min(1439, min));
        invalidate();
    }

    public void setOnScrubListener(OnScrubListener l) {
        this.listener = l;
    }

    @Override
    protected void onDraw(Canvas c) {
        super.onDraw(c);
        float w = getWidth();
        float h = getHeight();
        if (w <= 4f || h <= 4f) return;

        float pad = dp(4f);
        float availW = Math.max(1f, w - pad * 2f);
        float barTop = dp(5f);
        float barBottom = Math.max(barTop + dp(10f), h - dp(11f));
        float r = dp(4f);

        rect.set(pad, barTop, pad + availW, barBottom);
        c.drawRoundRect(rect, r, r, bgPaint);

        for (int s = 0; s < 48; s++) {
            if (!coveredSlots[s]) continue;
            float x0 = pad + (s / 48f) * availW;
            float x1 = pad + ((s + 1) / 48f) * availW;
            rect.set(x0, barTop, Math.max(x0 + dp(2f), x1), barBottom);
            c.drawRoundRect(rect, r, r, covPaint);
        }

        for (int hr = 1; hr < 24; hr++) {
            float gx = pad + (hr / 24f) * availW;
            c.drawLine(gx, barTop + dp(2f), gx, barBottom - dp(2f), gridPaint);
        }

        float dotY = Math.min(h - dp(3.5f), barBottom + dp(5.5f));
        for (int b = 0; b < 144; b++) {
            if (!eventBuckets[b]) continue;
            float tx = pad + ((b + 0.5f) / 144f) * availW;
            c.drawCircle(tx, dotY, dp(2.1f), dotPaint);
        }

        float px = pad + (selectedMinute / 1440f) * availW;
        rect.set(px - dp(1.4f), dp(1.5f), px + dp(1.4f), barBottom + dp(1.5f));
        c.drawRoundRect(rect, dp(1.5f), dp(1.5f), needlePaint);
        c.drawCircle(px, barTop, dp(4f), needlePaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (ev.getActionMasked() == MotionEvent.ACTION_DOWN
            || ev.getActionMasked() == MotionEvent.ACTION_MOVE
            || ev.getActionMasked() == MotionEvent.ACTION_UP) {
            if (getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            float pad = dp(4f);
            float availW = Math.max(1f, getWidth() - pad * 2f);
            float ratio = Math.max(0f, Math.min(1f, (ev.getX() - pad) / availW));
            selectedMinute = Math.round(ratio * 1439f);
            invalidate();
            if (ev.getActionMasked() == MotionEvent.ACTION_UP && listener != null) {
                listener.onMinuteSelected(selectedMinute);
            }
            return true;
        }
        return super.onTouchEvent(ev);
    }

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}
