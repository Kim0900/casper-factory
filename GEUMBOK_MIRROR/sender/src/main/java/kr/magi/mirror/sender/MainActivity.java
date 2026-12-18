package kr.magi.mirror.sender;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.TextView;
import kr.magi.mirror.common.LabActivity;
import kr.magi.mirror.common.TlsIdentity;
import kr.magi.mirror.common.Wire;

public final class MainActivity extends LabActivity {
    private StreamServer server;
    private EditText peer;
    private Preview preview;
    private long generation;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state); createControls("sender");
        text("금복 미러 · 합성 영상 송신");
        controls.addView(buildSasPanel());
        TextView address=text("Wi-Fi 연결 후 준비하세요");
        LinearLayout advanced=advancedSection();
        moveInto(advanced,text("이 기기의 64자리 지문 (양쪽 모두 직접 입력할 때만)"));
        TextView fingerprint=moveInto(advanced,text("")); fingerprint.setTextIsSelectable(true);
        peer=moveInto(advanced,input("태블릿의 64자리 기기 확인 코드 (비우면 6자리 숫자 비교)"));
        Spinner profile=new Spinner(this);
        profile.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,
                new String[]{"720p (1280×720) / 15fps / 1.5Mbps","540p (960×540) / 10fps / 0.8Mbps"}));
        controls.addView(profile);
        button("기기 확인 준비",()->prepare(fingerprint,address));
        button("합성 시험 시작",()->{
            if(server!=null) return;
            try {
                if(identity==null || route==null || !route.valid()) throw new IllegalStateException();
                String manual=peer.getText().toString().trim();
                if(!manual.isEmpty()) TlsIdentity.decodePin(manual);
                boolean low=profile.getSelectedItemPosition()==1;
                long current=++generation;
                server=new StreamServer(route,identity,manual.isEmpty()?null:manual,
                        code->main.post(()->{if(current==generation && server!=null) {showSas(code);message("두 화면의 6자리 숫자를 비교하세요");}}),
                        diagnostics,
                        low?960:1280,low?540:720,low?10:15,low?800000:1500000,
                        new SyntheticEncoder.Listener() {
                            @Override public void config(byte[] data) { }
                            @Override public void frame(Wire.Packet packet) { }
                            @Override public void preview(long frame) { main.post(()->{if(current==generation && server!=null) preview.update(frame);}); }
                            @Override public void failed() { }
                        },()->main.post(()->{if(current==generation) endSession("SOURCE_OR_NETWORK_ENDED");}));
                preview.bitmap=server.map(); watchRoute(); server.start();
                message(manual.isEmpty()?"태블릿 연결 대기 · 연결되면 6자리 숫자를 비교합니다":"태블릿 연결 대기 · 합성 지도만 전송합니다");
            } catch(Exception exception) { traceStartFailed(exception); endSession("START_FAILED"); message("기기 확인 코드와 Wi-Fi를 확인하세요 · "+diagnostics.trace.line()); }
        });
        button("비트레이트 절반으로 낮추기",()->{ if(server!=null) server.lowerBitrate(); });
        button("시험 중지",()->endSession("STOPPED"));
        button("진단 저장",this::saveDiagnostics);
        preview=new Preview(); controls.addView(preview,new LinearLayout.LayoutParams(-1,260));
        ScrollView scroll=new ScrollView(this); scroll.addView(controls); setContentView(scroll);
    }
    @Override protected void sasDecision(boolean match) { if(server!=null) server.sasDecision(match); }
    @Override protected void onTick() {
        if(server!=null) status.setText("합성 시험 중 · 생성 프레임 "+diagnostics.frames+" · 인증 연결 "+diagnostics.connections);
    }
    @Override protected void endSession(String reason) {
        traceEnd(reason); generation++; diagnostics.event(reason); hideSas();
        if(server!=null) {server.close(); server=null;}
        releaseIdentity();
        if(peer!=null) peer.setText("");
        if(preview!=null) {preview.bitmap=null; preview.invalidate();}
        message(endedMessage("다시 시작하려면 기기 확인을 준비하세요"));
    }
    private final class Preview extends View {
        Bitmap bitmap; long frame;
        final Paint paint=new Paint();
        Preview() {super(MainActivity.this);}
        void update(long frame) {this.frame=frame; invalidate();}
        @Override protected void onDraw(Canvas canvas) {
            canvas.drawColor(Color.BLACK);
            if(bitmap==null) return;
            float scale=Math.min((float)getWidth()/bitmap.getWidth(),(float)getHeight()/bitmap.getHeight());
            canvas.save(); canvas.translate((getWidth()-bitmap.getWidth()*scale)/2,(getHeight()-bitmap.getHeight()*scale)/2);
            canvas.scale(scale,scale); canvas.drawBitmap(bitmap,0,0,paint);
            for(int bit=0;bit<24;bit++) {
                paint.setColor((frame&(1L<<bit))!=0?Color.WHITE:Color.BLACK);
                canvas.drawRect(bit*bitmap.getWidth()/24f,bitmap.getHeight()*11/12f,
                        (bit+1)*bitmap.getWidth()/24f,bitmap.getHeight(),paint);
            }
            canvas.restore();
        }
    }
}
