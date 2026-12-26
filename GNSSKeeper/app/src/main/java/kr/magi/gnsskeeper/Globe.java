package kr.magi.gnsskeeper;

import android.graphics.Path;
import java.util.List;

/**
 * 돌아가는 지구본(장식). 정사영이며 화면 가운데 경도만 바뀐다.
 * 뒷면 점은 원 바깥(반지름 1~2배)으로 펼쳐 이어지게 하고, 원 안쪽만 잘라서 보여 준다.
 */
final class Globe {
    static final double LAT0 = Math.toRadians(28);
    static final float KOREA = 127.5f;
    private static final double SIN = Math.sin(LAT0), COS = Math.cos(LAT0);
    private final float[] o = new float[3];

    /** out = {x, y(위가 +), 앞면이면 1 뒷면이면 -1}. 단위는 지구본 반지름. */
    static void project(double lon, double lat, double lon0, float[] out) {
        double a = Math.toRadians(lon - lon0), b = Math.toRadians(lat), cb = Math.cos(b), sb = Math.sin(b), ca = Math.cos(a);
        double x = cb * Math.sin(a), y = COS * sb - SIN * cb * ca, z = SIN * sb + COS * cb * ca;
        if (z < 0) { double n = Math.hypot(x, y); if (n < 1e-6) { x = 2; y = 0; } else { x *= (2 - n) / n; y *= (2 - n) / n; } }
        out[0] = (float) x; out[1] = (float) y; out[2] = z < 0 ? -1 : 1;
    }

    /** 육지 전체를 한 경로로. 원 밖까지 뻗으므로 반드시 지구본 원으로 잘라서 그린다. 윤곽선 자료는 시계방향이다. */
    void land(List<float[]> rings, double lon0, float cx, float cy, float g, Path path) {
        path.rewind(); path.setFillType(Path.FillType.EVEN_ODD);
        for (float[] a : rings) {
            boolean front = false;
            for (int i = 0; i < a.length && !front; i += 2) { project(a[i], a[i + 1], lon0, o); front = o[2] > 0; }
            if (!front) continue;
            boolean back = false; double at = 0, r = 0, wind = 0;
            for (int i = 0; i < a.length; i += 2) {
                project(a[i], a[i + 1], lon0, o);
                double here = Math.atan2(o[1], o[0]), rr = Math.hypot(o[0], o[1]);
                if (i == 0) path.moveTo(cx + o[0] * g, cy - o[1] * g);
                else {
                    double turn = Math.IEEEremainder(here - at, 2 * Math.PI); wind += turn;
                    // 뒷면끼리 곧게 이으면 지구 한가운데를 가로지르므로 원을 따라 잇는다.
                    if (back && o[2] < 0) {
                        int steps = (int) (Math.abs(turn) / .08);
                        for (int k = 1; k <= steps; k++) {
                            double f = k / (steps + 1.0), q = at + turn * f, s = r + (rr - r) * f;
                            path.lineTo(cx + (float) (Math.cos(q) * s) * g, cy - (float) (Math.sin(q) * s) * g);
                        }
                    }
                    path.lineTo(cx + o[0] * g, cy - o[1] * g);
                }
                back = o[2] < 0; at = here; r = rr;
            }
            path.close();
            // 화면 정반대 지점을 품은 대륙은 안팎이 뒤집혀 펼쳐지므로 바깥 원을 더해 되돌린다.
            if (wind > Math.PI) path.addCircle(cx, cy, 3 * g, Path.Direction.CW);
        }
    }

    /** 30도 간격 경위선(앞면만). */
    void grid(double lon0, float cx, float cy, float g, Path path) {
        path.rewind();
        for (int lon = -180; lon < 180; lon += 30) line(lon, true, lon0, cx, cy, g, path);
        for (int lat = -60; lat <= 60; lat += 30) line(lat, false, lon0, cx, cy, g, path);
    }
    private void line(int fixed, boolean meridian, double lon0, float cx, float cy, float g, Path path) {
        boolean pen = false; int end = meridian ? 90 : 180;
        for (int v = -end; v <= end; v += 6) {
            if (meridian) project(fixed, v, lon0, o); else project(v, fixed, lon0, o);
            if (o[2] < 0) { pen = false; continue; }
            float x = cx + o[0] * g, y = cy - o[1] * g;
            if (pen) path.lineTo(x, y); else { path.moveTo(x, y); pen = true; }
        }
    }
}
