package kr.magi.kimsiljangwatch;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

/**
 * Independent foreground watchdog, separate package and process from
 * MessengerBotR. It never kills, restarts or modifies other apps; it only
 * evaluates signals and posts LOCAL notifications (Telegram direct send OFF).
 */
public final class WatchService extends Service {
    static final String CH_STATUS = "watch_status";
    static final String CH_ALERT = "watch_alert";
    static final String PREFS = "watch";
    static final String KEY_PLANNED_STOP = "planned_stop";
    private static final long TICK_MS = 60_000L;
    private static final int NOTE_FOREGROUND = 1;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WatchEngine engine;
    private EventLog log;
    private File stateFile;
    private int alertId = 100;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            evaluate();
            handler.postDelayed(this, TICK_MS);
        }
    };

    static String bootId(Context c) {
        return String.valueOf(Settings.Global.getInt(c.getContentResolver(),
                Settings.Global.BOOT_COUNT, -1));
    }

    static EventLog openLog(Context c) {
        final Context app = c.getApplicationContext();
        return new EventLog(new File(app.getFilesDir(), "watch.log"), new EventLog.Clock() {
            @Override public long wallMs() { return System.currentTimeMillis(); }
            @Override public long elapsedMs() { return SystemClock.elapsedRealtime(); }
            @Override public String bootId() { return WatchService.bootId(app); }
        });
    }

    @Override public void onCreate() {
        super.onCreate();
        createChannels();
        log = openLog(this);
        stateFile = new File(getFilesDir(), "state.txt");
        engine = new WatchEngine(log);
        try {
            if (stateFile.exists()) {
                engine.restore(new String(Files.readAllBytes(stateFile.toPath()),
                        StandardCharsets.UTF_8));
            }
        } catch (IOException ignored) {
            // start from defaults
        }
        engine.onStart(bootId(this));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = new Notification.Builder(this, CH_STATUS)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("김실장 감시 실행 중")
                .setContentText("로컬 감시만 수행 · 자동 복구 없음 · 신호 미연동 시 UNKNOWN")
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTE_FOREGROUND, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTE_FOREGROUND, n);
        }
        handler.removeCallbacks(tick);
        handler.post(tick);
        return START_STICKY;
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(tick);
        log.write("STOP", "-", "service");
        saveState();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private boolean networkValidated() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        if (cm == null) return false;
        Network net = cm.getActiveNetwork();
        NetworkCapabilities caps = net == null ? null : cm.getNetworkCapabilities(net);
        return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private void evaluate() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        List<WatchEngine.Alert> alerts = engine.tick(SystemClock.elapsedRealtime(),
                System.currentTimeMillis(), networkValidated(),
                p.getBoolean(KEY_PLANNED_STOP, false));
        NotificationManager nm = getSystemService(NotificationManager.class);
        for (WatchEngine.Alert a : alerts) {
            if (nm == null) break;
            nm.notify(alertId++, new Notification.Builder(this, CH_ALERT)
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setContentTitle(a.recovered ? "김실장 정상 복귀" : "김실장 장애 의심")
                    .setContentText(a.text())
                    .setStyle(new Notification.BigTextStyle().bigText(a.text()))
                    .setAutoCancel(true)
                    .build());
            if (alertId > 150) alertId = 100;
        }
        saveState();
    }

    private void saveState() {
        try {
            File tmp = new File(stateFile.getPath() + ".tmp");
            Files.write(tmp.toPath(), engine.save().getBytes(StandardCharsets.UTF_8));
            if (!tmp.renameTo(stateFile)) log.write("STATE_SAVE_FAIL", "-", "rename");
        } catch (IOException e) {
            log.write("STATE_SAVE_FAIL", "-", "io");
        }
    }

    private void createChannels() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel(CH_STATUS, "감시 상태",
                NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(CH_ALERT, "장애·복구 알림",
                NotificationManager.IMPORTANCE_HIGH));
    }
}
