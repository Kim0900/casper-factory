package kr.magi.mirror.common;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.List;

/** Only operational counters. Images, addresses, fingerprints and exception strings are never stored. */
public final class Diagnostics {
    private final long started = SystemClock.elapsedRealtime();
    private final List<String> rows = new ArrayList<>();
    private long lastSample = -60000;
    public volatile long frames, connections, resizes, decoderCreations, encoderCreations;
    /** Q-1217-C72: per-session stage trace (first failure preserved) and stutter metrics. */
    public final SessionTrace trace = new SessionTrace(SystemClock::elapsedRealtime, this::event);
    public final FlowMeter flow = new FlowMeter(1000);

    public synchronized void event(String event) {
        if (rows.size() < 600) rows.add((SystemClock.elapsedRealtime()-started) + ",event," + event);
    }

    public synchronized boolean sample(Context context) {
        PowerManager power = context.getSystemService(PowerManager.class);
        int thermal = Build.VERSION.SDK_INT >= 29 ? power.getCurrentThermalStatus() : -1;
        long elapsed = SystemClock.elapsedRealtime() - started;
        if (elapsed - lastSample >= 60000) {
            Intent battery = context.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            BatteryManager manager = context.getSystemService(BatteryManager.class);
            int level = battery == null ? -1 : battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = battery == null ? -1 : battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            int temperature = battery == null ? -1 : battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
            int plugged = battery == null ? -1 : battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1);
            long cpuMillis = android.os.Process.getElapsedCpuTime();
            long pssKiB = android.os.Debug.getPss();
            long charge = manager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
            if (rows.size() < 300) rows.add(elapsed+",sample,"+level+","+scale+","+temperature+","+plugged+","+charge+","+thermal+","+cpuMillis+","+pssKiB);
            lastSample = elapsed;
        }
        return thermal >= 3;
    }

    private String joinedRows() {
        StringBuilder text=new StringBuilder();
        for(String row:rows) text.append(row).append("\n");
        return text.toString();
    }

    /** Not synchronized on this: trace/flow locks are taken first and never while holding this lock (trace -> event order only). */
    public String export(String role) {
        String result=trace.line(), flowSummary=flow.summary();
        StringBuilder flowRows=new StringBuilder();
        for(String row:flow.rows()) flowRows.append(row).append("\n");
        synchronized(this) { return "GEUMBOK_SYNTHETIC_ONLY_V2\nmodel="+Build.MODEL+"\napi="+Build.VERSION.SDK_INT+"\nrole="+role+"\nframes="+frames+"\nconnections="+connections
                +"\nresizes="+resizes+"\nencoder_creations="+encoderCreations+"\ndecoder_creations="+decoderCreations
                +"\nsample_fields=elapsed_ms,type,level,scale,temperature_tenths_C,plugged,charge_uAh,thermal,cpu_ms,pss_KiB\n"
                +"background_policy=no_foreground_service,onStop_ends_session_NOT_VISIBLE\n"
                +"session_result="+result+"\n"
                +"stage_fields=elapsed_ms,event,STAGE,session,stage,OK|FAIL|ABORT,reason,stage_ms\n"
                +joinedRows()
                +flowSummary+"flow_fields="+FlowMeter.FIELDS+" (elapsed_ms is clock ms)\n"+flowRows+"\n"; }
    }
}
