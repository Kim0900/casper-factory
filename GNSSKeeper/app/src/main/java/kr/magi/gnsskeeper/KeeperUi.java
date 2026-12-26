package kr.magi.gnsskeeper;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** v0.4 화면 조립. 상태 판단은 KeeperModel, 실행은 Actions(MainActivity)가 맡는다. */
final class KeeperUi {
    interface Actions { void start(String mode); void stop(); void export(); void appSettings(); void batterySettings(); void hint(String text); }
    static final int LIVE = 0, DEVICE = 1, DETAIL = 2;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    final FrameLayout root;
    final RadarView radar;
    private final Context ctx; private final Actions act; private final float d;
    private final Backdrop bg; private final LinearLayout column, tabs;
    private final ScrollView scroll;
    private final View dot; private final TextView state, modeText, requestText, notice, satellites, satelliteDetail, legend;
    private final TextView lastFix, provider, elapsed, chartValue, logText, logRemain, logBadge;
    private final View statPanel, chartPanel; private final AccuracyChart chart; private final CapacityBar bar;
    private final ActionButton primary, secondary, export;
    private final LinearLayout[] pages = new LinearLayout[3];
    private int tab = LIVE, tabColor;

    KeeperUi(Context ctx, Actions act) {
        this.ctx = ctx; this.act = act; d = ctx.getResources().getDisplayMetrics().density;
        root = new FrameLayout(ctx); bg = new Backdrop(ctx); root.addView(bg, new FrameLayout.LayoutParams(MATCH, MATCH));
        column = vertical(); root.addView(column, new FrameLayout.LayoutParams(MATCH, MATCH));
        // 머리글
        LinearLayout head = row(); head.setPadding(dp(18), dp(4), dp(18), dp(7));
        head.addView(text("GNSS KEEPER", 19, Skin.TEXT, true)); dot = new View(ctx);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(dp(9), dp(9)); dl.setMargins(dp(9), 0, 0, 0); head.addView(dot, dl);
        state = text("", 13.5f, Skin.SUB, false); state.setId(R.id.txtState); state.setGravity(Gravity.END); head.addView(state, new LinearLayout.LayoutParams(0, WRAP, 1));
        column.addView(head, new LinearLayout.LayoutParams(MATCH, WRAP)); column.addView(line());
        scroll = new ScrollView(ctx); scroll.setVerticalScrollBarEnabled(false); scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        column.addView(scroll, new LinearLayout.LayoutParams(MATCH, 0, 1));
        FrameLayout stack = new FrameLayout(ctx); scroll.addView(stack);
        for (int i = 0; i < 3; i++) { pages[i] = vertical(); pages[i].setPadding(dp(18), dp(8), dp(18), dp(12)); stack.addView(pages[i], new FrameLayout.LayoutParams(MATCH, WRAP)); }

        // 현황
        LinearLayout live = pages[LIVE];
        LinearLayout strip = row(); modeText = text("", 14.5f, Skin.TEXT, true); requestText = text("", 14.5f, Skin.SUB, false); requestText.setGravity(Gravity.END);
        strip.addView(modeText, new LinearLayout.LayoutParams(0, WRAP, 1)); strip.addView(requestText); live.addView(strip, lp(0));
        notice = text("", 14.5f, 0xFFFFC27A, false); notice.setPadding(dp(12), dp(8), dp(12), dp(9)); notice.setVisibility(View.GONE);
        GradientDrawable warn = new GradientDrawable(); warn.setColor(0x33FFA033); warn.setCornerRadius(10 * d); warn.setStroke(px(), 0x88FFA033); notice.setBackground(warn);
        live.addView(notice, lp(6));
        radar = new RadarView(ctx); live.addView(radar, lp(2));
        satellites = text("", 16, Skin.TEXT, true); satellites.setGravity(Gravity.CENTER); live.addView(satellites, lp(0));
        satelliteDetail = text("", 14, Skin.SUB, false); satelliteDetail.setGravity(Gravity.CENTER); live.addView(satelliteDetail, lp(2));
        legend = text("● 위치 계산에 쓰는 위성   ○ 보이기만 하는 위성", 12.5f, Skin.SUB, false); legend.setGravity(Gravity.CENTER); live.addView(legend, lp(2));
        lastFix = value(); provider = value(); elapsed = value();
        LinearLayout stats = row(); stats.setBackground(Skin.glass(14 * d, px())); stats.setPadding(dp(6), dp(9), dp(6), dp(10));
        stats.addView(stat("마지막 위치", lastFix), new LinearLayout.LayoutParams(0, WRAP, 1)); stats.addView(stat("위치 출처", provider), new LinearLayout.LayoutParams(0, WRAP, 1));
        stats.addView(stat("기록 시간", elapsed), new LinearLayout.LayoutParams(0, WRAP, 1)); statPanel = stats; live.addView(stats, lp(8));
        LinearLayout cp = panel(); LinearLayout ch = row(); chartValue = text("", 15, Skin.TEXT, true);
        ch.addView(text("추정 정확도 · 최근 5분", 14.5f, Skin.TEXT, true), new LinearLayout.LayoutParams(0, WRAP, 1)); ch.addView(chartValue); cp.addView(ch);
        chart = new AccuracyChart(ctx); cp.addView(chart, lp(6)); chartPanel = cp; live.addView(cp, lp(8));
        LinearLayout lg = panel(); LinearLayout lh = row(); logBadge = text("", 13.5f, Skin.SUB, true); logBadge.setPadding(dp(9), dp(3), dp(9), dp(4));
        lh.addView(text("이번 기록 용량", 14.5f, Skin.TEXT, true), new LinearLayout.LayoutParams(0, WRAP, 1)); lh.addView(logBadge); lg.addView(lh);
        bar = new CapacityBar(ctx); lg.addView(bar, new LinearLayout.LayoutParams(MATCH, dp(7))); ((LinearLayout.LayoutParams) bar.getLayoutParams()).topMargin = dp(8);
        LinearLayout lf = row(); logRemain = text("", 13.5f, Skin.SUB, false); logText = text("", 13.5f, Skin.SUB, false);
        lf.addView(logRemain, new LinearLayout.LayoutParams(0, WRAP, 1)); lf.addView(logText); lg.addView(lf, lp(7)); live.addView(lg, lp(8));

        // 기기 상태(기존 6개 카드 그대로)
        LinearLayout dev = pages[DEVICE]; dev.addView(text("기기 상태", 18, Skin.TEXT, true), lp(4));
        int[][] ids = {{R.id.cardThermal, R.id.cardLocation}, {R.id.cardService, R.id.cardNetwork}, {R.id.cardPower, R.id.cardPermission}};
        for (int[] pair : ids) {
            LinearLayout r = row(); r.setBaselineAligned(false); r.setGravity(Gravity.FILL_VERTICAL);
            for (int i = 0; i < 2; i++) {
                TextView card = text("확인 중", 14.5f, Skin.SUB, false); card.setId(pair[i]); card.setMinHeight(dp(104)); card.setPadding(dp(12), dp(12), dp(12), dp(12)); card.setLineSpacing(4 * d, 1);
                LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, MATCH, 1); if (i == 1) l.leftMargin = dp(9); r.addView(card, l);
            }
            dev.addView(r, lp(9));
        }
        dev.addView(text("발열: 파랑 제한 없음 → 녹색 경미 → 노랑 주의 → 빨강 심함·긴급. 회색은 미확인 또는 중지입니다. 위치 색은 마지막 측정이 얼마나 지났는지이며, 실제 오차나 카카오콜 수신율이 아닙니다.", 13.5f, Skin.SUB, false), lp(12));
        dev.addView(link("앱 권한 설정", act::appSettings), lp(12)); dev.addView(link("배터리 최적화 설정 (자동 복구용)", act::batterySettings), lp(8));

        // 자세히
        LinearLayout det = pages[DETAIL]; det.addView(text("자세한 수신 정보", 18, Skin.TEXT, true), lp(4));
        LinearLayout dp1 = panel(); TextView detail = text("GNSS 기록이 아직 없습니다.", 14.5f, 0xFFD5DEE7, false); detail.setId(R.id.txtDetail); detail.setLineSpacing(4 * d, 1); dp1.addView(detail); det.addView(dp1, lp(9));
        det.addView(text("이 앱은 카카오 T 화면·버튼·네트워크·접근성 서비스에 접근하지 않습니다. 관찰만(PASSIVE)은 위치를 직접 요청하지 않고 다른 앱이 받은 위치만 기록합니다. 수신 유지(ACTIVE)는 GPS 요청을 추가합니다. 카카오콜 수신율 개선 효과는 확인되지 않았습니다.", 13.5f, Skin.SUB, false), lp(12));

        // 아래 고정 버튼과 탭
        column.addView(line());
        LinearLayout dock = row(); dock.setPadding(dp(18), dp(9), dp(18), dp(8)); dock.setBackgroundColor(0x33101A28);
        primary = new ActionButton(ctx); primary.setId(R.id.btnPrimary); secondary = new ActionButton(ctx); secondary.setId(R.id.btnSecondary); export = new ActionButton(ctx); export.setId(R.id.btnExport);
        dock.addView(primary, new LinearLayout.LayoutParams(0, WRAP, 1.25f));
        for (View b : new View[]{secondary, export}) { LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, WRAP, 1); l.leftMargin = dp(8); dock.addView(b, l); }
        column.addView(dock, new LinearLayout.LayoutParams(MATCH, WRAP)); column.addView(line());
        tabs = row(); column.addView(tabs, new LinearLayout.LayoutParams(MATCH, dp(58)));
        select(LIVE);
    }

    void setInsets(int top, int bottom) { column.setPadding(0, top, 0, bottom); }
    int tab() { return tab; }
    void select(int t) {
        tab = t; for (int i = 0; i < 3; i++) pages[i].setVisibility(i == t ? View.VISIBLE : View.GONE);
        scroll.scrollTo(0, 0); buildTabs(tabColor == 0 ? Skin.accent(KeeperModel.Accent.GRAY) : tabColor);
    }

    void render(KeeperModel m, String version, String message, float[][] history, boolean motion) {
        int col = Skin.accent(m.accent); boolean on = m.screen != KeeperModel.Mode.STOPPED && m.screen != KeeperModel.Mode.ERROR;
        bg.tint(col); dot.setBackground(oval(col)); set(state, "v" + version + " · " + m.pill);
        set(modeText, m.modeText); modeText.setTextColor(on ? col : Skin.SUB); set(requestText, m.requestText);
        set(notice, message); notice.setVisibility(message.isEmpty() ? View.GONE : View.VISIBLE);
        radar.show(m, motion && tab == LIVE);
        set(satellites, m.satellites); satellites.setVisibility(m.satellites.isEmpty() ? View.GONE : View.VISIBLE);
        set(satelliteDetail, m.satelliteDetail); int sky = m.sky.isEmpty() ? View.GONE : View.VISIBLE; satelliteDetail.setVisibility(sky); legend.setVisibility(sky);
        set(lastFix, m.lastFix); set(provider, m.provider); set(elapsed, m.elapsed);
        statPanel.setVisibility(on ? View.VISIBLE : View.GONE); chartPanel.setVisibility(on ? View.VISIBLE : View.GONE);
        if (on) chart.show(history, col);
        set(chartValue, m.digits.startsWith("-") ? "" : m.digits + " m"); chartValue.setTextColor(col);
        bar.show(m.logFraction, m.logFraction > .9f ? Skin.accent(KeeperModel.Accent.ORANGE) : col); set(logText, m.logText); set(logRemain, m.logRemain); set(logBadge, m.logBadge);
        boolean rec = "기록 중".equals(m.logBadge); int bc = rec ? Skin.RED : m.logBadge.startsWith("용량") ? 0xFFFFA033 : Skin.SUB;
        logBadge.setTextColor(bc); GradientDrawable b = new GradientDrawable(); b.setCornerRadius(7 * d); b.setColor(Skin.alpha(bc, 36)); b.setStroke(px(), Skin.alpha(bc, 120)); logBadge.setBackground(b);
        if (m.screen == KeeperModel.Mode.STOPPING) {
            primary.bind("기록 마무리 중", "잠시만 기다려 주세요", Skin.SUB, false, null, null);
            secondary.setVisibility(View.GONE); export.setVisibility(View.GONE);
        } else if (on) {
            primary.bind("기록 중지", "1초 길게 누르기", Skin.RED, false, () -> act.hint("중지하려면 1초 동안 길게 누르세요"), act::stop);
            secondary.setVisibility(View.GONE); export.setVisibility(View.VISIBLE);
            export.bind("로그 내보내기", "중지한 뒤 가능", Skin.SUB, false, () -> act.hint("기록을 중지한 뒤 내보낼 수 있습니다"), null);
        } else {
            int c = Skin.accent(KeeperModel.Accent.CYAN);
            primary.bind("수신 유지", "GPS 켜고 기록", c, true, () -> act.start(GnssSnapshot.MODE_ACTIVE), null);
            secondary.setVisibility(View.VISIBLE); secondary.bind("관찰만", "GPS 요청 안 함", c, false, () -> act.start(GnssSnapshot.MODE_PASSIVE), null);
            export.setVisibility(View.VISIBLE); export.bind("내보내기", "ZIP 저장", Skin.SUB, false, act::export, null);
        }
        if (tabColor != col) { tabColor = col; buildTabs(col); }
    }

    private void buildTabs(int col) {
        tabs.removeAllViews(); String[] names = {"현황", "기기 상태", "자세히"}; int[] icons = {R.drawable.ic_radar, R.drawable.ic_device, R.drawable.ic_detail};
        for (int i = 0; i < 3; i++) {
            final int t = i; int c = i == tab ? col : Skin.SUB; LinearLayout v = vertical(); v.setGravity(Gravity.CENTER_HORIZONTAL); v.setClickable(true); v.setOnClickListener(x -> select(t)); v.setContentDescription(names[i]);
            View top = new View(ctx); top.setBackgroundColor(i == tab ? col : 0); v.addView(top, new LinearLayout.LayoutParams(dp(84), dp(3)));
            ImageView im = new ImageView(ctx); im.setImageResource(icons[i]); im.setImageTintList(ColorStateList.valueOf(c)); LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(dp(24), dp(24)); l.topMargin = dp(6); v.addView(im, l);
            TextView n = text(names[i], 13.5f, c, i == tab); n.setGravity(Gravity.CENTER); v.addView(n); tabs.addView(v, new LinearLayout.LayoutParams(0, MATCH, 1));
        }
    }

    // ---- 부품 ----
    private int dp(float v) { return Math.round(v * d); }
    private int px() { return Math.max(1, dp(1)); }
    private static void set(TextView v, String s) { if (!s.contentEquals(v.getText())) v.setText(s); }
    private TextView text(String s, float size, int color, boolean bold) {
        TextView t = new TextView(ctx); t.setText(s); t.setTextSize(size); t.setTextColor(color); t.setTypeface(bold ? Skin.bold : Skin.regular); t.setIncludeFontPadding(false); t.setLineSpacing(0, 1.12f); return t;
    }
    private TextView value() { TextView t = text("", 17, Skin.TEXT, true); t.setGravity(Gravity.CENTER); t.setMaxLines(1); return t; }
    private View stat(String name, TextView value) { LinearLayout v = vertical(); TextView n = text(name, 13.5f, Skin.SUB, false); n.setGravity(Gravity.CENTER); v.addView(n); v.addView(value, lp(4)); return v; }
    private LinearLayout vertical() { LinearLayout l = new LinearLayout(ctx); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row() { LinearLayout l = new LinearLayout(ctx); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    private LinearLayout panel() { LinearLayout l = vertical(); l.setBackground(Skin.glass(14 * d, px())); l.setPadding(dp(14), dp(10), dp(14), dp(11)); return l; }
    private LinearLayout.LayoutParams lp(float top) { LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(MATCH, WRAP); l.topMargin = dp(top); return l; }
    private View line() { View v = new View(ctx); v.setBackgroundColor(Skin.LINE); v.setLayoutParams(new LinearLayout.LayoutParams(MATCH, px())); return v; }
    private static GradientDrawable oval(int c) { GradientDrawable g = new GradientDrawable(); g.setShape(GradientDrawable.OVAL); g.setColor(c); return g; }
    private View link(String label, Runnable run) {
        TextView t = text(label, 16, Skin.TEXT, true); t.setGravity(Gravity.CENTER); t.setMinHeight(dp(50)); t.setBackground(Skin.glass(12 * d, px())); t.setClickable(true); t.setOnClickListener(v -> run.run()); return t;
    }

    private static final class Backdrop extends View {
        private int tint; private final Paint base = new Paint(), glow = new Paint(), glow2 = new Paint();
        Backdrop(Context c) { super(c); }
        void tint(int c) { if (tint != c) { tint = c; build(); invalidate(); } }
        @Override protected void onSizeChanged(int w, int h, int ow, int oh) { build(); }
        private void build() {
            float w = getWidth(), h = getHeight(); if (w == 0 || h == 0) return;
            base.setShader(new LinearGradient(0, 0, 0, h, new int[]{0xFF101A2A, Skin.BG, 0xFF0B1420}, new float[]{0, .35f, 1}, Shader.TileMode.CLAMP));
            glow.setShader(new RadialGradient(w * .85f, h * .18f, w * .7f, Skin.alpha(tint, 34), 0, Shader.TileMode.CLAMP));
            glow2.setShader(new RadialGradient(w * .05f, h * .7f, w * .7f, Skin.alpha(tint, 28), 0, Shader.TileMode.CLAMP));
        }
        @Override protected void onDraw(Canvas c) { float w = getWidth(), h = getHeight(); c.drawRect(0, 0, w, h, base); c.drawRect(0, 0, w, h, glow); c.drawRect(0, 0, w, h, glow2); }
    }
}
