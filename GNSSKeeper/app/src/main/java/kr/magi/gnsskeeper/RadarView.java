package kr.magi.gnsskeeper;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextPaint;
import android.view.View;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * 레이더 화면. 위=북쪽(휴대폰이 향한 방향이 아님). 위성은 GnssStatus 의 실제 방위·고도로 찍고,
 * 안쪽일수록 높이 떠 있는 위성이다. 회전선은 장식이며 화면이 보이고 기록 중일 때만 돈다.
 */
final class RadarView extends View {
    private static final long TURN_MS = 5000L, FRAME_MS = 33L;
    private static final double LON0 = Math.toRadians(127.5), LAT0 = Math.toRadians(28);
    private static List<float[]> land;
    private final float d = getResources().getDisplayMetrics().density;
    private final float sp = Math.min(getResources().getDisplayMetrics().scaledDensity, d * 1.15f);
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();
    private KeeperModel m;
    private Bitmap base;
    private int baseColor;
    private SweepGradient sweep;
    private boolean animate;
    /** 시험·미리보기용 고정 각도. 음수면 실제 시각으로 돈다. */
    float fixedAngle = -1;

    RadarView(Context c) { super(c); tp.setTextAlign(Paint.Align.CENTER); }

    void show(KeeperModel model, boolean allowMotion) {
        m = model;
        animate = allowMotion && (model.screen == KeeperModel.Mode.LIVE || model.screen == KeeperModel.Mode.LATE
                || model.screen == KeeperModel.Mode.WAITING || model.screen == KeeperModel.Mode.STARTING);
        setContentDescription("추정 정확도 " + (model.digits.startsWith("-") ? "없음" : model.digits + "미터") + ", " + model.pill + ", " + model.satellites);
        invalidate();
    }
    boolean animating() { return animate && ValueAnimator.areAnimatorsEnabled(); }

    @Override protected void onMeasure(int ws, int hs) {
        int w = MeasureSpec.getSize(ws);
        setMeasuredDimension(w, (int) (2 * radius(w) + 42 * d));
    }
    private float radius(int w) { return Math.min(w / 2f - 24 * d, 139 * d); }
    @Override protected void onDetachedFromWindow() { super.onDetachedFromWindow(); base = null; }

    private static synchronized List<float[]> land(Resources r) {
        if (land != null) return land;
        List<float[]> out = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(r.openRawResource(R.raw.land_outline), StandardCharsets.US_ASCII))) {
            for (String line; (line = in.readLine()) != null; ) {
                String[] pts = line.split(",");
                float[] a = new float[pts.length * 2];
                for (int i = 0; i < pts.length; i++) {
                    int k = pts[i].indexOf(' ');
                    a[2 * i] = Float.parseFloat(pts[i].substring(0, k)); a[2 * i + 1] = Float.parseFloat(pts[i].substring(k + 1));
                }
                out.add(a);
            }
        } catch (IOException | RuntimeException ignored) { /* 배경 그림일 뿐: 없으면 지구본 윤곽만 그린다. */ }
        return land = out;
    }

    /** 정사영. out = {x, y, 앞면(1/-1)}. 뒷면은 가장자리로 밀어 도형이 끊기지 않게 한다. */
    private static void project(double lon, double lat, float cx, float cy, float r, float[] out) {
        double a = Math.toRadians(lon) - LON0, b = Math.toRadians(lat);
        double x = Math.cos(b) * Math.sin(a), y = Math.cos(LAT0) * Math.sin(b) - Math.sin(LAT0) * Math.cos(b) * Math.cos(a);
        double z = Math.sin(LAT0) * Math.sin(b) + Math.cos(LAT0) * Math.cos(b) * Math.cos(a);
        if (z < 0) { double n = Math.hypot(x, y); if (n > 1e-6) { x /= n; y /= n; } }
        out[0] = cx + (float) (x * r); out[1] = cy - (float) (y * r); out[2] = z < 0 ? -1 : 1;
    }

    /** 바뀌지 않는 부분(눈금·지구본)은 한 번만 그려 둔다. */
    private void buildBase(int col) {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        base = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); baseColor = col;
        Canvas c = new Canvas(base);
        float R = radius(w), cx = w / 2f, cy = h / 2f, g = R * .58f;
        p.setStyle(Paint.Style.FILL); p.setMaskFilter(null);
        p.setShader(new RadialGradient(cx, cy, R, new int[]{0, Skin.alpha(col, 10), Skin.alpha(col, 34)}, new float[]{.5f, .85f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, R, p);
        // 지구본
        p.setShader(new RadialGradient(cx - g * .3f, cy - g * .4f, g * 1.7f, new int[]{Skin.alpha(col, 74), Skin.alpha(col, 24), 0x22000000}, new float[]{0, .6f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, g, p); p.setShader(null);
        c.save(); Path globe = new Path(); globe.addCircle(cx, cy, g, Path.Direction.CW); c.clipPath(globe);
        float[] o = new float[3]; Path path = new Path();
        for (float[] a : land(getResources())) {
            boolean front = false, back = false; double at = 0; path.rewind();
            for (int i = 0; i < a.length; i += 2) {
                project(a[i], a[i + 1], cx, cy, g, o); front |= o[2] > 0;
                double here = Math.atan2(o[1] - cy, o[0] - cx);
                if (i == 0) path.moveTo(o[0], o[1]);
                else {
                    // 뒷면끼리는 곧은 선이 지구 한가운데를 가로지르므로 가장자리를 따라 잇는다.
                    if (back && o[2] < 0) {
                        double turn = Math.IEEEremainder(here - at, 2 * Math.PI); int steps = (int) (Math.abs(turn) / .08);
                        for (int k = 1; k <= steps; k++) { double q = at + turn * k / (steps + 1); path.lineTo(cx + (float) Math.cos(q) * g, cy + (float) Math.sin(q) * g); }
                    }
                    path.lineTo(o[0], o[1]);
                }
                back = o[2] < 0; at = here;
            }
            if (!front) continue;
            path.close();
            p.setStyle(Paint.Style.FILL); p.setColor(Skin.alpha(col, 58)); c.drawPath(path, p);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(d); p.setColor(Skin.alpha(col, 120)); c.drawPath(path, p);
        }
        p.setStrokeWidth(.7f * d); p.setColor(Skin.alpha(col, 44));
        for (int lon = -180; lon < 180; lon += 30) line(c, path, cx, cy, g, o, lon, true);
        for (int lat = -60; lat <= 60; lat += 30) line(c, path, cx, cy, g, o, lat, false);
        // 가운데 글자가 읽히도록 어둡게
        p.setStyle(Paint.Style.FILL);
        p.setShader(new RadialGradient(cx, cy + 4 * d, g, new int[]{0xB8050A14, 0x90050A14, 0}, new float[]{0, .62f, 1f}, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, g, p); p.setShader(null); c.restore();
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(3 * d); p.setColor(Skin.alpha(col, 110)); p.setMaskFilter(new BlurMaskFilter(7 * d, BlurMaskFilter.Blur.NORMAL));
        c.drawCircle(cx, cy, g, p); p.setMaskFilter(null);
        p.setStrokeWidth(1.3f * d); p.setColor(Skin.alpha(col, 190)); c.drawCircle(cx, cy, g, p);
        // 고도 원과 방위선
        p.setStrokeWidth(d); p.setColor(Skin.alpha(col, 40));
        for (int el = 0; el <= 60; el += 30) c.drawCircle(cx, cy, orbit(R, el), p);
        for (int a = 0; a < 360; a += 30) {
            double t = Math.toRadians(a); float s = (float) Math.sin(t), k = (float) -Math.cos(t);
            c.drawLine(cx + s * g, cy + k * g, cx + s * R * .93f, cy + k * R * .93f, p);
        }
        for (int a = 0; a < 360; a += 3) {
            boolean big = a % 30 == 0; double t = Math.toRadians(a); float s = (float) Math.sin(t), k = (float) -Math.cos(t);
            float r2 = R - 3 * d, r1 = r2 - (big ? 11 : 6) * d;
            p.setStrokeWidth((big ? 2.2f : 1.1f) * d); p.setColor(big ? Skin.alpha(col, 210) : 0x668FA3B5);
            c.drawLine(cx + s * r1, cy + k * r1, cx + s * r2, cy + k * r2, p);
        }
        p.setStrokeWidth(4 * d); p.setColor(Skin.alpha(col, 80)); p.setMaskFilter(new BlurMaskFilter(6 * d, BlurMaskFilter.Blur.NORMAL)); c.drawCircle(cx, cy, R, p);
        p.setMaskFilter(null); p.setStrokeWidth(1.6f * d); p.setColor(Skin.alpha(col, 200)); c.drawCircle(cx, cy, R, p);
        text(c, "북", cx, cy - R - 7 * d, 13.5f, Skin.SUB, true); text(c, "남", cx, cy + R + 17 * d, 13.5f, Skin.SUB, true);
        text(c, "동", cx + R + 13 * d, cy + 5 * d, 13.5f, Skin.SUB, true); text(c, "서", cx - R - 13 * d, cy + 5 * d, 13.5f, Skin.SUB, true);
        sweep = new SweepGradient(cx, cy, new int[]{0, 0, Skin.alpha(col, 120)}, new float[]{0, .83f, 1f});
    }
    private void line(Canvas c, Path path, float cx, float cy, float g, float[] o, int fixed, boolean meridian) {
        path.rewind(); boolean pen = false;
        for (int v = meridian ? -90 : -180; v <= (meridian ? 90 : 180); v += 5) {
            if (meridian) project(fixed, v, cx, cy, g, o); else project(v, fixed, cx, cy, g, o);
            if (o[2] < 0) { pen = false; continue; }
            if (pen) path.lineTo(o[0], o[1]); else { path.moveTo(o[0], o[1]); pen = true; }
        }
        c.drawPath(path, p);
    }
    /** 고도 90도(머리 위) = 지구본 바로 바깥, 0도(지평선) = 바깥 원. */
    static float orbit(float R, float elevation) { return R * (.62f + .27f * (90f - elevation) / 90f); }

    private void text(Canvas c, String s, float x, float y, float size, int color, boolean bold) {
        tp.setTypeface(bold ? Skin.bold : Skin.regular); tp.setTextSize(size * sp); tp.setColor(color); c.drawText(s, x, y, tp);
    }
    private void fit(Canvas c, String s, float x, float y, float size, int color, boolean bold, float max) {
        Typeface f = bold ? Skin.bold : Skin.regular; tp.setTypeface(f); tp.setTextSize(size * sp);
        while (tp.measureText(s) > max && tp.getTextSize() > 10.5f * sp) tp.setTextSize(tp.getTextSize() - sp * .5f);
        tp.setColor(color); c.drawText(s, x, y, tp);
    }

    @Override protected void onDraw(Canvas c) {
        KeeperModel m = this.m;
        if (m == null) return;
        int col = Skin.accent(m.accent);
        if (base == null || baseColor != col || base.getWidth() != getWidth() || base.getHeight() != getHeight()) buildBase(col);
        if (base == null) return;
        c.drawBitmap(base, 0, 0, null);
        float R = radius(getWidth()), cx = getWidth() / 2f, cy = getHeight() / 2f, g = R * .58f;
        boolean moving = animating();
        float angle = fixedAngle >= 0 ? fixedAngle : moving ? SystemClock.uptimeMillis() % TURN_MS * 360f / TURN_MS : -1; // 북쪽 기준 시계방향
        if (angle >= 0) {
            c.save(); Path ring = new Path(); ring.addCircle(cx, cy, R - 2 * d, Path.Direction.CW); c.clipPath(ring);
            Path core = new Path(); core.addCircle(cx, cy, g + d, Path.Direction.CW); c.clipOutPath(core); // 가운데 숫자를 덮지 않는다
            matrix.setRotate(angle - 90, cx, cy); sweep.setLocalMatrix(matrix);
            p.setStyle(Paint.Style.FILL); p.setShader(sweep); c.drawCircle(cx, cy, R, p); p.setShader(null);
            double t = Math.toRadians(angle); float s = (float) Math.sin(t), k = (float) -Math.cos(t);
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(2 * d); p.setColor(Skin.alpha(col, 230));
            c.drawLine(cx + s * g, cy + k * g, cx + s * R, cy + k * R, p); c.restore();
            // 바깥쪽 흐르는 호(장식)
            RectF out = new RectF(cx - R - 5 * d, cy - R - 5 * d, cx + R + 5 * d, cy + R + 5 * d);
            p.setStrokeCap(Paint.Cap.ROUND); p.setStrokeWidth(1.8f * d); p.setColor(Skin.alpha(col, 150));
            for (int i = 0; i < 3; i++) c.drawArc(out, angle * -.5f + i * 120 + 20, 42, false, p);
            p.setStrokeCap(Paint.Cap.BUTT);
        }
        for (SkyView.Sat s : m.sky) {
            if (!s.placed()) continue;
            double t = Math.toRadians(s.azimuth); float r = orbit(R, s.elevation);
            float x = cx + (float) Math.sin(t) * r, y = cy - (float) Math.cos(t) * r;
            float behind = angle < 0 ? 180 : ((angle - s.azimuth) % 360 + 360) % 360; // 회전선이 방금 지나간 위성은 밝게
            float glow = Math.max(0f, 1f - behind / 90f);
            if (s.used) {
                p.setStyle(Paint.Style.FILL); p.setColor(Skin.alpha(col, (int) (70 + 130 * glow))); c.drawCircle(x, y, (6.5f + 3 * glow) * d, p);
                p.setColor(0xFFE9FFFF); c.drawCircle(x, y, 3.1f * d, p);
            } else {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.2f * d); p.setColor(Skin.alpha(Skin.SUB, (int) (110 + 110 * glow))); c.drawCircle(x, y, 3f * d, p);
            }
        }
        // 가운데 숫자
        float h = 46 * d, unit = 22 * d, w = SevenSeg.width(m.digits, h), x = cx - (w + unit) / 2, top = cy - 49 * d;
        boolean none = m.digits.startsWith("-");
        SevenSeg.draw(c, m.digits, x, top, h, none ? Skin.alpha(col, 130) : col, d);
        text(c, "m", x + w + 13 * d, top + h, 21, none ? Skin.alpha(col, 130) : col, true);
        text(c, "추정 정확도", cx, cy + 16 * d, 13.5f, Skin.SUB, false);
        tp.setTypeface(Skin.bold); tp.setTextSize(14.5f * sp);
        float max = g * 1.86f, pw = Math.min(max, tp.measureText(m.pill) + 34 * d);
        RectF pill = new RectF(cx - pw / 2, cy + 24 * d, cx + pw / 2, cy + 50 * d);
        p.setStyle(Paint.Style.FILL); p.setColor(0xCC0A1420); c.drawRoundRect(pill, 9 * d, 9 * d, p); p.setColor(Skin.alpha(col, 40)); c.drawRoundRect(pill, 9 * d, 9 * d, p);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(1.1f * d); p.setColor(Skin.alpha(col, 140)); c.drawRoundRect(pill, 9 * d, 9 * d, p);
        p.setStyle(Paint.Style.FILL); p.setColor(col); c.drawCircle(pill.left + 12 * d, pill.centerY(), 3.6f * d, p);
        fit(c, m.pill, cx + 6 * d, pill.centerY() + 5.2f * d, 14.5f, Skin.TEXT, true, pw - 30 * d);
        if (moving && isShown()) postInvalidateDelayed(FRAME_MS);
    }
}

/** 7세그먼트 LED 숫자. 숫자·마침표·빼기표만. */
final class SevenSeg {
    private static final String[] MAP = {"abcdef", "bc", "abged", "abgcd", "fgbc", "afgcd", "afgedc", "abc", "abcdefg", "abcfgd"};
    private SevenSeg() { }
    private static float advance(char ch, float w) { return ch == '.' ? w * .36f : w * 1.2f; }
    static float width(String s, float h) {
        float w = h * .54f, t = 0; for (int i = 0; i < s.length(); i++) t += advance(s.charAt(i), w); return t - w * .2f;
    }
    static void draw(Canvas c, String s, float x, float top, float h, int color, float d) {
        Paint on = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG), ghost = new Paint(Paint.ANTI_ALIAS_FLAG);
        on.setColor(color); glow.setColor(Skin.alpha(color, 90)); glow.setMaskFilter(new BlurMaskFilter(6 * d, BlurMaskFilter.Blur.NORMAL)); ghost.setColor(0x14FFFFFF);
        float w = h * .54f, t = h * .13f;
        c.save(); c.skew(-.07f, 0); c.translate(.07f * (top + h / 2), 0);
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '.') {
                RectF r = new RectF(x, top + h - t * 1.1f, x + t * 1.1f, top + h); c.drawRect(r, glow); c.drawRect(r, on);
            } else {
                String lit = ch == '-' ? "g" : ch >= '0' && ch <= '9' ? MAP[ch - '0'] : "";
                for (char seg = 'a'; seg <= 'g'; seg++) {
                    Path q = segment(seg, x, top, w, h, t);
                    if (lit.indexOf(seg) >= 0) { c.drawPath(q, glow); c.drawPath(q, on); } else c.drawPath(q, ghost);
                }
            }
            x += advance(ch, w);
        }
        c.restore();
    }
    private static Path segment(char s, float x, float y, float w, float h, float t) {
        float g = t * .12f, top = y + t / 2, mid = y + h / 2, bot = y + h - t / 2; Path q = new Path();
        if (s == 'a' || s == 'g' || s == 'd') {
            float cy = s == 'a' ? top : s == 'g' ? mid : bot;
            q.moveTo(x + t / 2 + g, cy); q.lineTo(x + t + g, cy - t / 2); q.lineTo(x + w - t - g, cy - t / 2);
            q.lineTo(x + w - t / 2 - g, cy); q.lineTo(x + w - t - g, cy + t / 2); q.lineTo(x + t + g, cy + t / 2);
        } else {
            float cx = s == 'f' || s == 'e' ? x + t / 2 : x + w - t / 2, a = s == 'f' || s == 'b' ? top : mid, b = s == 'f' || s == 'b' ? mid : bot;
            q.moveTo(cx, a + g); q.lineTo(cx + t / 2, a + t / 2 + g); q.lineTo(cx + t / 2, b - t / 2 - g);
            q.lineTo(cx, b - g); q.lineTo(cx - t / 2, b - t / 2 - g); q.lineTo(cx - t / 2, a + t / 2 + g);
        }
        q.close(); return q;
    }
}

/** 최근 5분 추정 정확도 선(아래로 갈수록 정확). */
final class AccuracyChart extends View {
    private final float d = getResources().getDisplayMetrics().density;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private float[][] data = new float[0][];
    private int color = 0xFF4FE3E8;
    AccuracyChart(Context c) { super(c); }
    void show(float[][] data, int color) { this.data = data; this.color = color; invalidate(); }
    @Override protected void onMeasure(int ws, int hs) { setMeasuredDimension(MeasureSpec.getSize(ws), (int) (40 * d)); }
    /** 세로 눈금: 최대값을 10·20·50·100… 으로 올린다. */
    static float scale(float[][] data) {
        float max = 0; for (float[] v : data) max = Math.max(max, v[1]);
        for (float s : new float[]{10, 20, 50, 100, 200, 500}) if (max <= s) return s;
        return max;
    }
    @Override protected void onDraw(Canvas c) {
        float w = getWidth() - 40 * d, h = getHeight() - 4 * d, max = scale(data);
        p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(d); p.setColor(0x33A0B9D2);
        c.drawLine(0, 2 * d, w, 2 * d, p); c.drawLine(0, h, w, h, p);
        tp.setTypeface(Skin.regular); tp.setTextSize(12 * Math.min(getResources().getDisplayMetrics().scaledDensity, d * 1.15f)); tp.setColor(Skin.SUB);
        c.drawText((int) max + "m", w + 6 * d, 11 * d, tp); c.drawText("0m", w + 6 * d, h, tp);
        if (data.length < 2) { c.drawText("자료를 모으는 중", 2 * d, h / 2 + 5 * d, tp); return; }
        Path line = new Path(); float last = -1, x = 0, y = 0;
        float window = AccuracyHistory.WINDOW_NANOS / 1e9f;
        for (float[] v : data) {
            x = w * (1 - Math.min(1, v[0] / window)); y = h - (h - 4 * d) * Math.min(1, v[1] / max);
            if (last < 0 || last - v[0] > 10) line.moveTo(x, y); else line.lineTo(x, y); // 10초 넘는 공백은 잇지 않는다
            last = v[0];
        }
        p.setStrokeWidth(2 * d); p.setColor(color); p.setStrokeJoin(Paint.Join.ROUND); c.drawPath(line, p);
        p.setStyle(Paint.Style.FILL); p.setColor(Skin.alpha(color, 90)); c.drawCircle(x, y, 6 * d, p); p.setColor(0xFFE9FFFF); c.drawCircle(x, y, 2.8f * d, p);
    }
}

/** 기록 용량 막대. */
final class CapacityBar extends View {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); private float f; private int color;
    CapacityBar(Context c) { super(c); }
    void show(float fraction, int color) { f = fraction; this.color = color; invalidate(); }
    @Override protected void onDraw(Canvas c) {
        float h = getHeight(), r = h / 2; p.setShader(null); p.setColor(0x33A0B9D2); c.drawRoundRect(0, 0, getWidth(), h, r, r, p);
        if (f <= 0) return;
        float w = Math.max(h, getWidth() * f);
        p.setShader(new LinearGradient(0, 0, w, 0, Skin.alpha(color, 150), color, Shader.TileMode.CLAMP)); c.drawRoundRect(0, 0, w, h, r, r, p);
    }
}
