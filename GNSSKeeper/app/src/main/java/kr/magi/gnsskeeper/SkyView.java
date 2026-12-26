package kr.magi.gnsskeeper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * v0.4 화면 표시 전용: GnssStatus 신호 항목을 고유 위성(위성계+번호)으로 합친다. L1·L5 를 함께 받는 위성은
 * 신호 항목이 2개이므로 그대로 세면 실제보다 많아 보인다. 기록(CSV)의 신호 항목 수는 바꾸지 않는다.
 */
final class SkyView {
    static final class Sat {
        final int constellation, svid;
        final float azimuth, elevation, cn0;
        final boolean used;
        Sat(int constellation, int svid, float azimuth, float elevation, float cn0, boolean used) {
            this.constellation = constellation; this.svid = svid; this.azimuth = azimuth;
            this.elevation = elevation; this.cn0 = cn0; this.used = used;
        }
        /** 방위·고도를 아직 모르는 위성은 지도에 찍지 않는다(0,0 이면 북쪽 지평선에 몰려 보인다). */
        boolean placed() {
            return !Float.isNaN(azimuth) && !Float.isNaN(elevation) && elevation > 0f && elevation <= 90f;
        }
    }

    private SkyView() { }

    static List<Sat> merge(int[] constellation, int[] svid, float[] azimuth, float[] elevation, float[] cn0, boolean[] used) {
        Map<Integer, Sat> out = new LinkedHashMap<>();
        for (int i = 0; i < constellation.length; i++) {
            int key = constellation[i] * 1000 + svid[i];
            Sat old = out.get(key);
            out.put(key, old == null ? new Sat(constellation[i], svid[i], azimuth[i], elevation[i], cn0[i], used[i])
                    : new Sat(constellation[i], svid[i], azimuth[i], elevation[i], Math.max(old.cn0, cn0[i]), old.used || used[i]));
        }
        return Collections.unmodifiableList(new ArrayList<>(out.values()));
    }

    static int used(List<Sat> sats) { int n = 0; for (Sat s : sats) if (s.used) n++; return n; }

    static String name(int constellation) {
        switch (constellation) {
            case 1: return "GPS";
            case 2: return "SBAS";
            case 3: return "글로나스";
            case 4: return "QZSS";
            case 5: return "베이더우";
            case 6: return "갈릴레오";
            case 7: return "나빅";
            default: return "기타";
        }
    }

    /** 위치 계산에 쓰인 위성만 위성계별로. 많은 순. */
    static String summary(List<Sat> sats) {
        Map<Integer, Integer> n = new LinkedHashMap<>();
        for (Sat s : sats) if (s.used) n.merge(s.constellation, 1, Integer::sum);
        List<Map.Entry<Integer, Integer>> e = new ArrayList<>(n.entrySet());
        e.sort((a, b) -> b.getValue() - a.getValue());
        StringBuilder b = new StringBuilder();
        for (Map.Entry<Integer, Integer> x : e) {
            if (b.length() > 0) b.append(" · ");
            b.append(name(x.getKey())).append(' ').append(x.getValue());
        }
        return b.toString();
    }
}
