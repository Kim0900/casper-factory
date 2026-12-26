package kr.magi.gnsskeeper;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/** 큰 버튼. 짧게 누르기와 1초 길게 누르기를 따로 둔다(중지를 실수로 누르지 않게). */
final class ActionButton extends View {
    static final long HOLD_MS = 1000L;
    private final float d = getResources().getDisplayMetrics().density;
    private final float sp = Math.min(getResources().getDisplayMetrics().scaledDensity, d * 1.15f);
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private String title = "", sub = "";
    private int color; private boolean solid, held;
    private Runnable onTap, onHold;
    private float progress;
    private ValueAnimator hold;
    ActionButton(Context c) { super(c); tp.setTextAlign(Paint.Align.CENTER); setClickable(true); setFocusable(true); }

    void bind(String title, String sub, int color, boolean solid, Runnable onTap, Runnable onHold) {
        boolean changed = !this.title.equals(title);
        this.title = title; this.sub = sub; this.color = color; this.solid = solid; this.onTap = onTap; this.onHold = onHold;
        setContentDescription(title + ". " + sub);
        if (changed) cancelHold();
        invalidate();
    }
    String title() { return title; }
    private void cancelHold() { if (hold != null) hold.cancel(); hold = null; progress = 0; invalidate(); }
    /** 길게 누르기가 끝났을 때(시험에서도 직접 부른다). */
    void fireHold() { if (onHold != null) onHold.run(); }

    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                held = false; setPressed(true);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                if (onHold != null) {
                    hold = ValueAnimator.ofFloat(0f, 1f); hold.setDuration(HOLD_MS); hold.setInterpolator(null);
                    hold.addUpdateListener(a -> { progress = (float) a.getAnimatedValue(); invalidate(); });
                    hold.start();
                    // 애니메이션을 꺼 둔 휴대폰에서도 정확히 1초를 재도록 타이머를 따로 쓴다.
                    postDelayed(timer, HOLD_MS);
                }
                break;
            case MotionEvent.ACTION_UP:
                boolean inside = e.getX() >= 0 && e.getX() <= getWidth() && e.getY() >= 0 && e.getY() <= getHeight(), was = held;
                setPressed(false); removeCallbacks(timer); cancelHold();
                if (!was && inside) performClick();
                break;
            case MotionEvent.ACTION_CANCEL: setPressed(false); removeCallbacks(timer); cancelHold(); break;
            default:
        }
        return true;
    }
    private final Runnable timer = () -> { held = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); fireHold(); };
    @Override protected void onDetachedFromWindow() { removeCallbacks(timer); cancelHold(); super.onDetachedFromWindow(); }
    @Override public boolean performClick() { super.performClick(); if (onTap != null) onTap.run(); return true; }
    @Override protected void drawableStateChanged() { super.drawableStateChanged(); invalidate(); }
    @Override protected void onMeasure(int ws, int hs) { setMeasuredDimension(MeasureSpec.getSize(ws), (int) (60 * d)); }
    @Override protected void onDraw(Canvas c) {
        RectF r = new RectF(d, d, getWidth() - d, getHeight() - d); float rad = 13 * d;
        p.setStyle(Paint.Style.FILL); p.setColor(solid ? color : Skin.alpha(color, 38)); c.drawRoundRect(r, rad, rad, p);
        if (isPressed()) { p.setColor(0x22FFFFFF); c.drawRoundRect(r, rad, rad, p); }
        if (progress > 0) { c.save(); c.clipRect(0, 0, getWidth() * progress, getHeight()); p.setColor(Skin.alpha(color, 130)); c.drawRoundRect(r, rad, rad, p); c.restore(); }
        if (!solid) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.4f * d); p.setColor(Skin.alpha(color, 170)); c.drawRoundRect(r, rad, rad, p); }
        int fg = solid ? 0xFF04202B : Skin.TEXT; float cx = getWidth() / 2f, cy = getHeight() / 2f;
        tp.setTypeface(Skin.bold); tp.setTextSize(18.5f * sp); tp.setColor(fg);
        c.drawText(TextUtils.ellipsize(title, tp, getWidth() - 16 * d, TextUtils.TruncateAt.END).toString(), cx, cy - d, tp);
        tp.setTypeface(Skin.regular); tp.setTextSize(13.5f * sp); tp.setColor(solid ? fg : Skin.SUB);
        c.drawText(TextUtils.ellipsize(sub, tp, getWidth() - 16 * d, TextUtils.TruncateAt.END).toString(), cx, cy + 19 * d, tp);
    }
}
