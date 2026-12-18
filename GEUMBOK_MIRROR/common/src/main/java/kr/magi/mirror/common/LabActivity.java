package kr.magi.mirror.common;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

public abstract class LabActivity extends Activity {
    protected final Handler main = new Handler(Looper.getMainLooper());
    protected Diagnostics diagnostics = new Diagnostics();
    protected LinearLayout controls;
    protected TextView status;
    /** Q-1217-C72 [3]: one line with the current stage or the preserved first failure. */
    protected TextView stageLine;
    protected String role;
    protected TlsIdentity identity;
    protected WifiRoute route;
    protected volatile boolean visible;
    private final Runnable monitor = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            if (getSystemService(KeyguardManager.class).isDeviceLocked()) endSession("LOCKED");
            if (diagnostics.sample(LabActivity.this)) endSession("THERMAL_SEVERE");
            onTick();
            if (stageLine != null) stageLine.setText(diagnostics.trace.line());
            main.postDelayed(this, 250);
        }
    };

    protected void createControls(String role) {
        this.role = role;
        controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setPadding(12, 8, 12, 8);
        status = text("합성 시험용 · 연결 후 두 화면의 6자리 숫자를 비교하세요");
        stageLine = text(diagnostics.trace.line());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    protected TextView text(String value) {
        TextView view = new TextView(this);
        view.setText(value); view.setTextSize(14); controls.addView(view);
        return view;
    }
    protected EditText input(String hint) {
        EditText view = new EditText(this);
        view.setHint(hint); view.setSingleLine(true); view.setTextSize(14);
        view.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        if (android.os.Build.VERSION.SDK_INT >= 26) view.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        controls.addView(view); return view;
    }
    protected Button button(String title, Runnable action) {
        Button button = new Button(this); button.setText(title);
        if (action != null) button.setOnClickListener(view -> action.run());
        controls.addView(button); return button;
    }
    /** Collapsed "고급: 지문 직접 입력" area; views created with text()/input() can be moved into it. */
    protected LinearLayout advancedSection() {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setVisibility(View.GONE);
        Button toggle = button("고급: 지문 직접 입력 ▸", null);
        toggle.setOnClickListener(view -> {
            boolean open = section.getVisibility() != View.VISIBLE;
            section.setVisibility(open ? View.VISIBLE : View.GONE);
            toggle.setText(open ? "고급: 지문 직접 입력 ▾" : "고급: 지문 직접 입력 ▸");
        });
        controls.addView(section);
        return section;
    }
    protected <T extends View> T moveInto(LinearLayout parent, T view) {
        controls.removeView(view); parent.addView(view); return view;
    }

    /** Large six-digit SAS with [일치]/[불일치]; hidden until the pairing exchange produces a code. */
    protected LinearLayout sasPanel;
    private TextView sasCode, sasHint;
    private Button sasMatch, sasMismatch;
    protected LinearLayout buildSasPanel() {
        sasPanel = new LinearLayout(this);
        sasPanel.setOrientation(LinearLayout.VERTICAL);
        sasPanel.setVisibility(View.GONE);
        sasHint = new TextView(this); sasHint.setTextSize(16);
        sasHint.setText("두 화면의 숫자가 같으면 [일치]를 누르세요");
        sasCode = new TextView(this); sasCode.setTextSize(56); sasCode.setGravity(android.view.Gravity.CENTER);
        sasCode.setLetterSpacing(0.15f);
        LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        sasMatch = new Button(this); sasMatch.setText("일치");
        sasMismatch = new Button(this); sasMismatch.setText("불일치");
        sasMatch.setOnClickListener(view -> sasPressed(true));
        sasMismatch.setOnClickListener(view -> sasPressed(false));
        row.addView(sasMatch, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(sasMismatch, new LinearLayout.LayoutParams(0, -2, 1));
        sasPanel.addView(sasHint); sasPanel.addView(sasCode); sasPanel.addView(row);
        return sasPanel;
    }
    protected void showSas(String code) {
        if (sasPanel == null) return;
        sasCode.setText(code.substring(0, 3) + " " + code.substring(3));
        sasHint.setText("두 화면의 숫자가 같으면 [일치]를 누르세요 · 120초 안에");
        sasMatch.setEnabled(true); sasMismatch.setEnabled(true);
        sasPanel.setVisibility(View.VISIBLE);
    }
    protected void hideSas() {
        if (sasPanel == null) return;
        sasPanel.setVisibility(View.GONE); sasCode.setText("");
    }
    private void sasPressed(boolean match) {
        sasMatch.setEnabled(false); sasMismatch.setEnabled(false);
        sasHint.setText(match ? "상대 기기의 [일치]를 기다리는 중" : "불일치 · 세션을 종료합니다");
        sasDecision(match);
    }
    /** Forwarded to the transport's SasExchange; video starts only after both sides confirm. */
    protected void sasDecision(boolean match) { }

    protected void message(String message) { main.post(() -> status.setText(message)); }

    protected void prepare(TextView fingerprint, TextView address) {
        endSession("PREPARE");
        SessionTrace trace = diagnostics.trace;
        trace.begin();
        trace.enter(SessionTrace.Stage.PREPARE);
        try {
            try { route = WifiRoute.select(this); }
            catch (java.io.IOException exception) { trace.fail(SessionTrace.Stage.PREPARE, SessionTrace.Reason.NETWORK); throw exception; }
            identity = new TlsIdentity();
            fingerprint.setText(identity.fingerprint());
            address.setText("Wi-Fi 주소  " + route.address.getHostAddress());
            trace.ok(SessionTrace.Stage.PREPARE);
            message("연결되면 두 화면의 6자리 숫자가 같은지 확인하세요");
        } catch (Exception exception) {
            if (trace.current() != null) trace.fail(null, SessionTrace.classify(SessionTrace.Stage.PREPARE, exception));
            endSession("PREPARE_FAILED"); message("Wi-Fi 또는 기기 확인 준비 실패 · " + trace.line());
        }
    }

    /** Called first by every endSession(): closes the stage trace without overwriting an earlier failure. */
    protected final void traceEnd(String reason) {
        if (!"PREPARE".equals(reason) || diagnostics.trace.active()) diagnostics.trace.end(SessionTrace.endReason(reason));
    }
    /** Start button failure: recorded as a PREPARE-stage failure (a new trace session if none is active). */
    protected final void traceStartFailed(Exception exception) {
        SessionTrace trace = diagnostics.trace;
        if (!trace.active()) trace.begin();
        SessionTrace.Reason reason = identity == null || route == null ? SessionTrace.Reason.NOT_PREPARED
                : !route.valid() ? SessionTrace.Reason.NETWORK : SessionTrace.classify(SessionTrace.Stage.PREPARE, exception);
        trace.fail(SessionTrace.Stage.PREPARE, reason);
    }
    protected final String endedMessage(String tail) { return "시험 종료 · " + diagnostics.trace.line() + " · " + tail; }

    protected void watchRoute() {
        WifiRoute selected=route;
        selected.watch(() -> main.post(() -> {if(route==selected) endSession("NETWORK_CHANGED");}));
    }
    protected void saveDiagnostics() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/plain")
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, "geumbok-"+role+"-diagnostics.txt");
        startActivityForResult(intent, 71);
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == 71 && result == RESULT_OK && data != null) {
            try (OutputStream output = getContentResolver().openOutputStream(data.getData())) {
                if (output != null) output.write(diagnostics.export(role).getBytes(StandardCharsets.UTF_8));
            } catch (Exception exception) { message("진단 저장 실패"); }
        }
    }
    @Override protected void onStart() { super.onStart(); visible = true; main.post(monitor); }
    @Override protected void onStop() {
        visible = false; main.removeCallbacks(monitor);
        // Q-1217-C72 [4]: no foreground service exists, so onStop always ends the session. Record why the screen went away.
        android.os.PowerManager power = getSystemService(android.os.PowerManager.class);
        String context = isChangingConfigurations() ? "config_change" : isFinishing() ? "finishing"
                : (power != null && !power.isInteractive()) ? "screen_off" : "background";
        diagnostics.event("NOT_VISIBLE_CONTEXT," + context);
        endSession("NOT_VISIBLE"); super.onStop();
    }
    protected void onTick() { }
    protected final void releaseIdentity() {
        if (route != null) { route.close(); route = null; }
        if (identity != null) { identity.close(); identity = null; }
    }
    protected abstract void endSession(String reason);
}
