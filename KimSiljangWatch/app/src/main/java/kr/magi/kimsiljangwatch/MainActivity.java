package kr.magi.kimsiljangwatch;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Status screen: start watchdog, planned-stop toggle, battery settings, recent log. */
public final class MainActivity extends Activity {
    private TextView status;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 48, 32, 32);

        Button start = new Button(this);
        start.setText("감시 시작");
        start.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(
                    Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            }
            startForegroundService(new Intent(this, WatchService.class));
            refresh();
        });

        Button planned = new Button(this);
        planned.setOnClickListener(v -> {
            SharedPreferences p = getSharedPreferences(WatchService.PREFS, MODE_PRIVATE);
            boolean now = !p.getBoolean(WatchService.KEY_PLANNED_STOP, false);
            p.edit().putBoolean(WatchService.KEY_PLANNED_STOP, now).apply();
            WatchService.openLog(this).write(now ? "PLANNED_STOP_ON" : "PLANNED_STOP_OFF", "-", "user");
            refresh();
        });

        Button battery = new Button(this);
        battery.setText("배터리 최적화 설정 열기(수동 해제)");
        battery.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)));

        status = new TextView(this);
        status.setTextIsSelectable(true);
        ScrollView sv = new ScrollView(this);
        sv.addView(status);

        root.addView(start);
        root.addView(planned);
        root.addView(battery);
        root.addView(sv);
        setContentView(root);
        plannedButton = planned;
    }

    private Button plannedButton;

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        boolean stop = getSharedPreferences(WatchService.PREFS, MODE_PRIVATE)
                .getBoolean(WatchService.KEY_PLANNED_STOP, false);
        plannedButton.setText(stop ? "봇 정상 종료 해제(감시 알림 재개)" : "봇 정상 종료 표시(알림 중지)");
        status.setText("버전 0.1.0 · 자동 복구 OFF · 텔레그램 직접 발송 OFF\n"
                + "봇 신호 연동: 미연동(승인 전) → 모든 봇 UNKNOWN\n"
                + "운영시간 16:30~08:30 KST · 300초 주기 · 연속 2회 누락 시 알림\n\n최근 기록\n"
                + WatchService.openLog(this).tail(40));
    }
}
