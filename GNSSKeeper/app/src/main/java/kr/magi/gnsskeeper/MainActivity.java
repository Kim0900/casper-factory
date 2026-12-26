package kr.magi.gnsskeeper;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.WindowInsets;
import android.widget.TextView;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int REQ_LOCATION = 10, REQ_NOTIFICATION = 11;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private KeeperUi ui;
    private TextView detail;
    private String pendingMode, pendingCause = GnssKeeperService.CAUSE_MANUAL, notice = "";
    private boolean permissionInFlight, notificationChecked, waitingSettings;
    private String hint = "";
    private long hintUntil;
    private final Runnable refresh = new Runnable() {
        @Override public void run() { render(); handler.postDelayed(this, 1000); }
    };
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ui = new KeeperUi(this, new KeeperUi.Actions() {
            @Override public void start(String mode) { requestStart(mode); }
            @Override public void stop() { requestStop(); }
            @Override public void export() { startActivity(new Intent(MainActivity.this, LogExportActivity.class)); }
            @Override public void appSettings() { openAppSettings(); }
            @Override public void batterySettings() { openBatterySettings(); }
            @Override public void hint(String text) { hint = text; hintUntil = SystemClock.elapsedRealtime() + 4000L; render(); }
        });
        setContentView(ui.root); detail = findViewById(R.id.txtDetail);
        getWindow().setDecorFitsSystemWindows(false);
        ui.root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets i = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            ui.setInsets(i.top, i.bottom); return insets;
        });
        if (saved != null) {
            pendingMode = saved.getString("pending_mode"); notice = saved.getString("notice", "");
            pendingCause = saved.getString("pending_cause", GnssKeeperService.CAUSE_MANUAL);
            permissionInFlight = saved.getBoolean("permission_in_flight");
            notificationChecked = saved.getBoolean("notification_checked"); waitingSettings = saved.getBoolean("waiting_settings");
        }
        if (saved == null) handleRestore(getIntent());
    }
    private void requestStop() {
        pendingMode = null; waitingSettings = false;
        try { startService(new Intent(this, GnssKeeperService.class).setAction(GnssKeeperService.ACTION_STOP)); }
        catch (SecurityException | IllegalStateException ex) { notice = "중지 요청 실패: 앱을 다시 열어 확인하세요"; }
        render();
    }
    // §18-3: settings list navigation only — no REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission/dialog.
    private void openBatterySettings() {
        try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
        catch (RuntimeException ex) { notice = "설정 → 배터리에서 GNSS Keeper를 절전 예외 앱으로 추가하세요"; render(); }
    }
    private void openAppSettings() {
        pendingMode = null;
        try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); }
        catch (RuntimeException ex) { notice = "Android 설정에서 이 앱의 권한을 확인하세요"; render(); }
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent); setIntent(intent); handleRestore(intent);
    }
    /** §18-2: the "꺼졌습니다 — 눌러서 다시 켜기" notification opens the app; the start happens in the foreground. */
    private void handleRestore(Intent intent) {
        if (intent == null) return;
        String mode = intent.getStringExtra(GnssKeeperService.EXTRA_RESTORE_MODE);
        intent.removeExtra(GnssKeeperService.EXTRA_RESTORE_MODE);
        if (GnssSnapshot.MODE_ACTIVE.equals(mode) || GnssSnapshot.MODE_PASSIVE.equals(mode)) {
            requestStart(mode, GnssKeeperService.CAUSE_NOTIFICATION);
        }
    }
    private boolean batteryOptimizationIgnored() {
        PowerManager pm = getSystemService(PowerManager.class);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }
    private boolean preciseAllowed() { return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED; }
    private boolean locationEnabled() {
        LocationManager lm = getSystemService(LocationManager.class);
        return lm != null && lm.isLocationEnabled();
    }
    private void requestStart(String mode) { requestStart(mode, GnssKeeperService.CAUSE_MANUAL); }
    private void requestStart(String mode, String cause) {
        if (permissionInFlight) return;
        if ("STOPPING".equals(GnssSnapshot.phase)) { notice = "이전 세션 기록을 종료하고 있습니다. 완료 후 다시 시작하세요"; render(); return; }
        pendingMode = mode; pendingCause = cause; notice = ""; notificationChecked = false;
        if (!getPackageManager().hasSystemFeature(PackageManager.FEATURE_LOCATION_GPS)) {
            pendingMode = null; notice = "GNSS를 지원하는 기기가 필요합니다"; render(); return;
        }
        if (!preciseAllowed()) {
            permissionInFlight = true;
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOCATION);
        } else continueStart();
    }
    private void continueStart() {
        if (pendingMode == null || permissionInFlight) return;
        // Recheck actual permission after every dialog/settings return; grantResults[0] is insufficient.
        if (!preciseAllowed()) {
            pendingMode = null; waitingSettings = false;
            notice = checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                    ? "대략적 위치만 허용됨: 앱 설정에서 ‘정확한 위치’를 켠 후 시작하세요"
                    : "위치 권한이 거부됨: 앱 설정에서 위치 권한을 허용하세요";
            render(); return;
        }
        if (!locationEnabled()) {
            if (waitingSettings) { pendingMode = null; waitingSettings = false; notice = "기기 위치가 꺼져 있어 시작하지 않았습니다"; render(); return; }
            waitingSettings = true; notice = "기기 위치를 켠 후 앱으로 돌아오세요";
            try { startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)); }
            catch (RuntimeException ex) { pendingMode = null; waitingSettings = false; notice = "기기 위치 설정을 열 수 없습니다"; }
            render(); return;
        }
        waitingSettings = false;
        if (Build.VERSION.SDK_INT >= 33 && !notificationChecked
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationChecked = true; permissionInFlight = true;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFICATION); return;
        }
        String mode = pendingMode, cause = pendingCause; pendingMode = null; pendingCause = GnssKeeperService.CAUSE_MANUAL;
        // Notification denial does not prohibit a user-started location foreground service.
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            notice = "알림이 차단되어 알림창에 상태가 표시되지 않을 수 있습니다. 앱 화면에서 실행 상태를 확인하세요";
        try {
            if (!preciseAllowed() || !locationEnabled()) throw new SecurityException();
            startForegroundService(new Intent(this, GnssKeeperService.class).setAction(
                    GnssSnapshot.MODE_PASSIVE.equals(mode) ? GnssKeeperService.ACTION_START_PASSIVE : GnssKeeperService.ACTION_START_ACTIVE)
                    .putExtra(GnssKeeperService.EXTRA_CAUSE, cause));
        } catch (SecurityException | IllegalStateException | IllegalArgumentException ex) {
            notice = "시작 요청 실패: 위치 권한·기기 위치 설정을 확인하고 앱을 연 상태에서 다시 시작하세요";
        }
        render();
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == REQ_LOCATION || request == REQ_NOTIFICATION) { permissionInFlight = false; continueStart(); }
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        out.putString("pending_mode", pendingMode); out.putString("pending_cause", pendingCause); out.putString("notice", notice);
        out.putBoolean("permission_in_flight", permissionInFlight); out.putBoolean("notification_checked", notificationChecked);
        out.putBoolean("waiting_settings", waitingSettings); super.onSaveInstanceState(out);
    }
    @Override protected void onResume() {
        super.onResume(); handler.post(refresh);
        if (pendingMode != null && !permissionInFlight) continueStart();
    }
    @Override protected void onPause() { handler.removeCallbacks(refresh); super.onPause(); }
    private static String age(long timestamp, long now) { return timestamp <= 0 ? "수신 없음" : String.format(Locale.KOREA, "%.1f초 전", Math.max(0, now - timestamp) / 1e9); }
    private void render() {
        long now = SystemClock.elapsedRealtimeNanos();
        DeviceDashboard.render(this, now);
        boolean active = GnssSnapshot.MODE_ACTIVE.equals(GnssSnapshot.mode);
        boolean freshFix = GnssSnapshot.running && GnssSnapshot.fresh(GnssSnapshot.lastFixElapsedRealtimeNanos, now);
        boolean freshStatus = GnssSnapshot.running && active && GnssSnapshot.fresh(GnssSnapshot.lastStatusNanos, now);
        boolean freshRaw = GnssSnapshot.running && active && GnssSnapshot.fresh(GnssSnapshot.lastMeasurementNanos, now);
        KeeperModel model = KeeperModel.of(KeeperModel.State.read(), now);
        StringBuilder message = new StringBuilder();
        if (SystemClock.elapsedRealtime() < hintUntil) message.append(hint);
        for (String s : new String[]{notice, GnssSnapshot.lastError}) if (!s.isEmpty()) { if (message.length() > 0) message.append('\n'); message.append(s); }
        PowerManager pm = getSystemService(PowerManager.class);
        boolean motion = pm == null || !pm.isPowerSaveMode(); // 절전 모드에서는 회전 애니메이션을 돌리지 않는다
        ui.render(model, BuildConfig.VERSION_NAME, message.toString(), GnssSnapshot.history.recent(now), motion);
        StringBuilder text = new StringBuilder();
        if (!notice.isEmpty()) text.append(notice).append("\n\n");
        if (!GnssSnapshot.lastError.isEmpty()) text.append(GnssSnapshot.lastError).append("\n\n");
        RecoveryState recovery = new RecoveryStore(this).load();
        if (recovery.halted) text.append("자동 복구 중단됨(10분 내 반복 실패) — 시작 버튼으로 직접 켜면 해제됩니다\n\n");
        text.append("자동 복구: ").append(recovery.runIntent ? "켜짐(정지 버튼으로 끄면 재시작 안 함)" : "꺼짐").append("\n")
                .append("배터리 최적화: ").append(batteryOptimizationIgnored() ? "예외 적용됨" : "예외 아님 — ‘배터리 최적화 설정’에서 제외 권장").append("\n")
                .append("삼성: 설정 → 배터리 → 백그라운드 사용 한도 → 절전 예외 앱에 추가, ‘사용하지 않는 앱을 절전 상태로 전환’ 끄기\n");
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            text.append("알림 권한 꺼짐 — 자동 복구 실패를 알릴 수 없음\n");
        text.append("\n");
        text.append("공통 관찰: PASSIVE · ").append(GnssSnapshot.observerRegistered ? "등록됨" : "미등록").append("\n")
                .append("원 공급자: ").append(GnssSnapshot.sourceProvider.isEmpty() ? "N/A" : GnssSnapshot.sourceProvider).append("\n")
                .append("마지막 수신: ").append(age(GnssSnapshot.lastObserverNanos, now)).append("\n")
                .append("위치 측정 시각: ").append(age(GnssSnapshot.lastFixElapsedRealtimeNanos, now)).append("\n")
                .append("추정 정확도: ").append(freshFix && !Float.isNaN(GnssSnapshot.accuracyM) ? String.format(Locale.KOREA, "%.1f m", GnssSnapshot.accuracyM) : "N/A (미수신 또는 오래된 자료)").append("\n")
                .append("속도: ").append(freshFix && !Float.isNaN(GnssSnapshot.speedMps) ? String.format(Locale.KOREA, "%.1f km/h", GnssSnapshot.speedMps * 3.6f) : "N/A").append("\n")
                .append("수신 간격: ").append(GnssSnapshot.lastGapMs < 0 ? "N/A" : GnssSnapshot.lastGapMs + " ms").append("\n")
                .append("공통 관찰 표본: ").append(GnssSnapshot.observerSamples).append("\n\n")
                .append("ACTIVE 진단 · 위성 상태: ").append(GnssSnapshot.statusRegistered ? "등록됨" : "미등록").append("\n")
                .append("신호 항목(사용/관측): ").append(freshStatus ? GnssSnapshot.satellitesUsed + "/" + GnssSnapshot.satellitesVisible : "N/A").append("\n")
                .append("L1/L5 유사 대역 항목: ").append(freshStatus ? GnssSnapshot.l1Count + "/" + GnssSnapshot.l5Count : "N/A").append("\n")
                .append("위성 상태 수신: ").append(age(GnssSnapshot.lastStatusNanos, now)).append("\n")
                .append("Raw 콜백: ").append(GnssSnapshot.measurementsRegistered ? "등록됨" : "미등록").append(" · ")
                .append(freshRaw ? "수신 중" : "N/A (미수신/오래됨)").append("\n")
                .append("Raw 수신: ").append(age(GnssSnapshot.lastMeasurementNanos, now)).append(" · 누적 ").append(GnssSnapshot.measurementEvents).append("회\n\n")
                .append("Clock discontinuity: ").append(freshRaw ? Integer.toString(GnssSnapshot.clockDiscontinuity) : "N/A").append("\n\n")
                .append("신선도 표시 기준: 5초. PASSIVE 무수신 시 ACTIVE로 자동 전환하지 않습니다.\n")
                .append("신호 항목 수는 고유 위성 수가 아니며, 추정 정확도는 실제 오차 측정값이 아닙니다.\n")
                .append("기록 경로: ").append(GnssSnapshot.logDir.isEmpty() ? "아직 없음" : GnssSnapshot.logDir);
        detail.setText(text.toString());
    }
}
