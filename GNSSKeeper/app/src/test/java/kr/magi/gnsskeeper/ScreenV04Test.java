package kr.magi.gnsskeeper;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import android.Manifest;
import android.app.Application;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.location.LocationManager;
import android.view.ContextThemeWrapper;
import android.view.View;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

/** v0.4 화면: 상태 판단, 위성 합치기, 버튼 연결, 실제 화면 코드를 PNG로 그리기. 실기기·실제 위성 수신은 범위 밖. */
@RunWith(RobolectricTestRunner.class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = 36, qualifiers = "ko-w411dp-h891dp-xxhdpi")
public final class ScreenV04Test {
    private static final long S = 1_000_000_000L, NOW = 100_000 * S;
    @Before @After public void reset() {
        GnssSnapshot.phase = "STOPPED"; GnssSnapshot.mode = GnssSnapshot.MODE_NONE; GnssSnapshot.running = false; GnssSnapshot.lastError = ""; GnssSnapshot.resetMeasurements();
    }
    private static KeeperModel.State state(String mode) {
        KeeperModel.State s = new KeeperModel.State(); s.phase = "RUNNING"; s.running = true; s.mode = mode; s.provider = "gps";
        s.fixNanos = NOW - S / 2; s.accuracy = 3.8f; s.sessionStartNanos = NOW - 15502 * S; s.logUsed = 42_500_000L; return s;
    }

    @Test public void satellitesWithTwoBandsCountOnce() {
        List<SkyView.Sat> l = SkyView.merge(new int[]{1, 1, 6, 5}, new int[]{12, 12, 12, 7}, new float[]{10, 10, 20, 30}, new float[]{40, 40, 50, 0},
                new float[]{30, 41, 20, 10}, new boolean[]{false, true, true, false});
        assertEquals(3, l.size()); assertEquals(2, SkyView.used(l)); assertEquals(41f, l.get(0).cn0, 0); assertTrue(l.get(0).used);
        assertFalse("고도 0(미확인)은 찍지 않는다", l.get(2).placed());
        assertEquals("GPS 1 · 갈릴레오 1", SkyView.summary(l));
    }
    @Test public void historyKeepsFiveMinutesAndDropsInvalid() {
        AccuracyHistory h = new AccuracyHistory(); h.add(NOW, Float.NaN); assertEquals(0, h.recent(NOW).length);
        for (int i = 0; i < 1000; i++) { h.add(NOW + i * S, i); h.add(NOW + i * S + S / 2, i + .5f); }
        float[][] r = h.recent(NOW + 999 * S); assertEquals(300, r.length); assertEquals(999.5f, r[299][1], 0); assertEquals(299f, r[0][0], .6f);
        assertEquals(0, h.recent(NOW + 2000 * S).length);
    }
    @Test public void historyIsSafeWhileRecordingAndDrawingOverlap() throws Exception {
        AccuracyHistory h = new AccuracyHistory(); Throwable[] bad = new Throwable[1]; boolean[] done = new boolean[1];
        Thread w = new Thread(() -> { for (int i = 0; i < 200_000; i++) { h.add(NOW + i * S, 5); if (i % 777 == 0) h.clear(); } synchronized (done) { done[0] = true; } });
        w.setUncaughtExceptionHandler((t, e) -> bad[0] = e); w.start();
        while (true) { synchronized (done) { if (done[0] || bad[0] != null) break; } for (float[] v : h.recent(NOW)) assertEquals(5f, v[1], 0); }
        w.join(); assertNull(bad[0]);
    }
    @Test public void modelStates() {
        KeeperModel.State a = state("ACTIVE"); KeeperModel m = KeeperModel.of(a, NOW);
        assertEquals(KeeperModel.Mode.LIVE, m.screen); assertEquals("3.8", m.digits); assertEquals("4:18:22", m.elapsed); assertEquals("40.5 / 100 MB", m.logText); assertEquals("약 6시간 더 기록 가능", m.logRemain);
        a.fixNanos = NOW - 12 * S; m = KeeperModel.of(a, NOW); assertEquals(KeeperModel.Mode.LATE, m.screen); assertEquals("오래된 정확도는 숫자로 보이지 않는다", "--.-", m.digits); assertEquals(KeeperModel.Accent.ORANGE, m.accent);
        KeeperModel.State p = state("PASSIVE"); p.fixNanos = NOW - 12 * S; assertEquals("관찰만은 무수신이 정상", KeeperModel.Accent.CYAN, KeeperModel.of(p, NOW).accent);
        p.sky = sky(); p.statusNanos = NOW; assertTrue(KeeperModel.of(p, NOW).sky.isEmpty());
        a.sky = sky(); a.statusNanos = NOW - 6 * S; assertTrue("오래된 위성은 지운다", KeeperModel.of(a, NOW).sky.isEmpty());
        a.capped = true; m = KeeperModel.of(a, NOW); assertEquals("", m.logRemain); assertTrue(m.logBadge.startsWith("용량 가득"));
        a = state("ACTIVE"); a.sessionStartNanos = NOW - 60 * S; assertEquals("10분 전에는 추정하지 않는다", "", KeeperModel.of(a, NOW).logRemain);
        KeeperModel.State off = new KeeperModel.State(); off.mode = "ACTIVE"; m = KeeperModel.of(off, NOW); assertEquals(KeeperModel.Mode.STOPPED, m.screen); assertEquals("기록 대기", m.modeText); assertEquals("위치 요청 없음", m.requestText);
    }
    @Test public void buttonsStartAndStopTheSameServiceActions() {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.POST_NOTIFICATIONS);
        shadowOf(app.getPackageManager()).setSystemFeature("android.hardware.location.gps", true);
        shadowOf(app.getSystemService(LocationManager.class)).setLocationEnabled(true);
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get();
        a.findViewById(R.id.btnPrimary).performClick();
        Intent i = shadowOf(a).getNextStartedService(); assertEquals(GnssKeeperService.ACTION_START_ACTIVE, i.getAction());
        a.findViewById(R.id.btnSecondary).performClick();
        assertEquals(GnssKeeperService.ACTION_START_PASSIVE, shadowOf(a).getNextStartedService().getAction());
        GnssSnapshot.phase = "RUNNING"; GnssSnapshot.running = true; GnssSnapshot.mode = "ACTIVE";
        a.onNewIntent(new Intent()); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2));
        ActionButton stop = a.findViewById(R.id.btnPrimary); assertEquals("기록 중지", stop.title());
        stop.performClick(); assertNull("짧게 누르면 중지되지 않는다", shadowOf(a).getNextStartedService());
        a.findViewById(R.id.btnExport).performClick(); assertNull(shadowOf(a).getNextStartedActivity());
        stop.fireHold(); assertEquals(GnssKeeperService.ACTION_STOP, shadowOf(a).getNextStartedService().getAction());
    }

    private static List<SkyView.Sat> sky() {
        List<SkyView.Sat> l = new ArrayList<>(); Random r = new Random(7); int[][] n = {{1, 10, 2}, {6, 8, 2}, {5, 13, 5}, {3, 6, 3}, {4, 2, 1}};
        for (int[] k : n) for (int i = 0; i < k[1] + k[2]; i++) l.add(new SkyView.Sat(k[0], i + 1, r.nextInt(360), 5 + r.nextInt(80), 20 + r.nextInt(25), i < k[1]));
        return l;
    }
    private void shot(String name, KeeperModel.State s, String message, int tab, float scale) throws Exception { shot(name, s, message, tab, scale, 48); }
    private void shot(String name, KeeperModel.State s, String message, int tab, float scale, float angle) throws Exception {
        Application app = RuntimeEnvironment.getApplication(); android.content.res.Configuration conf = new android.content.res.Configuration(app.getResources().getConfiguration()); conf.fontScale = scale;
        ContextThemeWrapper ctx = new ContextThemeWrapper(app.createConfigurationContext(conf), R.style.Theme_GNSSKeeper);
        String font = System.getenv("KEEPER_PREVIEW_FONT");
        if (font != null) { Skin.regular = Typeface.createFromFile(font + "-Regular.ttc"); Skin.bold = Typeface.createFromFile(font + "-Bold.ttc"); }
        KeeperUi ui = new KeeperUi(ctx, new KeeperUi.Actions() {
            public void start(String m) { } public void stop() { } public void export() { } public void appSettings() { } public void batterySettings() { } public void hint(String t) { }
        });
        ui.setInsets(90, 60); ui.radar.fixedAngle = s.running ? angle % 360 : -1; ui.radar.fixedGlobe = name.startsWith("m_") ? angle / 4 : 0; ui.select(tab);
        float[][] h = new float[280][2]; for (int i = 0; i < 280; i++) { h[i][0] = 280 - i; h[i][1] = (float) (4.4 + 1.3 * Math.sin(i / 17.0) + .5 * Math.sin(i / 5.0)) + (i > 150 && i < 165 ? 5 : 0); }
        ui.render(KeeperModel.of(s, NOW), "0.4.1", message, s.running ? h : new float[0][], false);
        int w = 1233, hh = 2673; ui.root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(hh, View.MeasureSpec.EXACTLY)); ui.root.layout(0, 0, w, hh);
        Bitmap b = Bitmap.createBitmap(w, hh, Bitmap.Config.ARGB_8888); ui.root.draw(new Canvas(b)); assertTrue(b.getPixel(w / 2, hh / 2) != 0);
        String dir = System.getenv("KEEPER_PREVIEW_DIR");
        if (dir != null) { new File(dir).mkdirs(); try (FileOutputStream o = new FileOutputStream(new File(dir, name + ".png"))) { if (name.startsWith("m_")) b = Bitmap.createScaledBitmap(b, 411, 891, true); b.compress(Bitmap.CompressFormat.PNG, 100, o); } }
    }
    @Test public void screens() throws Exception {
        KeeperModel.State a = state("ACTIVE"); a.logUsed = 13_000_000L; a.sky = sky(); a.statusNanos = NOW; shot("1_active", a, "", KeeperUi.LIVE, 1f); shot("6_big_font", a, "", KeeperUi.LIVE, 1.3f);
        KeeperModel.State l = state("ACTIVE"); l.fixNanos = NOW - 42 * S; l.logUsed = 13_000_000L; shot("2_late", l, "", KeeperUi.LIVE, 1f);
        shot("3_stopped", new KeeperModel.State(), "", KeeperUi.LIVE, 1f);
        KeeperModel.State p = state("PASSIVE"); p.provider = "fused"; shot("4_passive", p, "중지하려면 1초 동안 길게 누르세요", KeeperUi.LIVE, 1f);
        if (System.getenv("KEEPER_PREVIEW_DIR") != null) for (int i = 0; i < 100; i++) shot(String.format("m_%02d", i), a, "", KeeperUi.LIVE, 1f, i * 14.4f); // 회전선 5초, 지구본 20초
        shot("5_detail", a, "", KeeperUi.DETAIL, 1f);
    }
    /** 돌아가는 지구본: 5도마다 그린 땅을, 화면 점을 위도·경도로 되돌려 지도 자료와 직접 대조한다. */
    @Test public void globeMatchesTheMapAtEveryAngle() {
        List<float[]> rings = RadarView.land(RuntimeEnvironment.getApplication().getResources()); assertEquals(40, rings.size());
        int n = 200; float g = 90, c0 = 100; Globe globe = new Globe(); android.graphics.Path path = new android.graphics.Path(), clip = new android.graphics.Path();
        clip.addCircle(c0, c0, g, android.graphics.Path.Direction.CW); android.graphics.Paint p = new android.graphics.Paint(); p.setColor(0xFFFFFFFF);
        double s0 = Math.sin(Globe.LAT0), k0 = Math.cos(Globe.LAT0); int inverted = 0;
        for (int lon0 = 0; lon0 < 360; lon0 += 5) {
            Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888); Canvas c = new Canvas(b); c.clipPath(clip); globe.land(rings, lon0, c0, c0, g, path); c.drawPath(path, p);
            android.graphics.RectF box = new android.graphics.RectF(); path.computeBounds(box, true); if (box.width() > 5.9f * g) inverted++;
            int all = 0, bad = 0;
            for (int py = 0; py < n; py += 3) for (int px = 0; px < n; px += 3) {
                double x = (px + .5 - c0) / g, y = -(py + .5 - c0) / g, r2 = x * x + y * y; if (r2 > .9) continue;
                double z = Math.sqrt(1 - r2), lat = Math.toDegrees(Math.asin(y * k0 + z * s0)), lon = lon0 + Math.toDegrees(Math.atan2(x, z * k0 - y * s0));
                boolean land = false; for (float[] a : rings) land |= inside(a, lon, lat);
                all++; if (land != (b.getPixel(px, py) >>> 24 > 127)) bad++;
            }
            assertTrue("경도 " + lon0 + ": " + bad + "/" + all, bad < all * .05);
        }
        assertTrue("정반대 대륙 처리 경로가 실제로 시험돼야 한다", inverted > 0);
    }
    private static boolean inside(float[] a, double lon, double lat) {
        for (int s = -720; s <= 360; s += 360) {
            boolean in = false; double x0 = a[0];
            for (int i = 2; i < a.length; i += 2) {
                double x1 = x0 + Math.IEEEremainder(a[i] - x0, 360), y0 = a[i - 1], y1 = a[i + 1];
                if (y0 > lat != y1 > lat && lon + s < x0 + (lat - y0) / (y1 - y0) * (x1 - x0)) in = !in;
                x0 = x1;
            }
            if (in) return true;
        }
        return false;
    }
    @Test public void deviceTabWithRealActivity() throws Exception {
        MainActivity a = Robolectric.buildActivity(MainActivity.class).setup().get(); shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2));
        assertFalse(((android.widget.TextView) a.findViewById(R.id.txtDetail)).getText().toString().isEmpty());
        for (int id : new int[]{R.id.cardThermal, R.id.cardPermission}) assertNotNull(a.findViewById(id));
    }
}
