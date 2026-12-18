package kr.magi.mirror.receiver;

import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.AdapterView;
import kr.magi.mirror.common.Geometry;
import kr.magi.mirror.common.LabActivity;
import kr.magi.mirror.common.TlsIdentity;
import kr.magi.mirror.common.PresentationGate;

public final class MainActivity extends LabActivity implements TextureView.SurfaceTextureListener {
    private TextureView video;
    private TextView cover;
    private Surface surface;
    private StreamClient client;
    private int sourceWidth=1280,sourceHeight=720;
    private Geometry.Mode mode=Geometry.Mode.FIT;
    private float centerX=.5f,centerY=.5f,zoom=2;
    private long lastPresented;
    private final PresentationGate presentationGate=new PresentationGate();
    private final Runnable freshnessCheck=new Runnable() {
        @Override public void run() {
            if(!visible) return;
            if(client!=null && (lastPresented==0 || SystemClock.elapsedRealtime()-lastPresented>=600))
                cover.setVisibility(View.VISIBLE);
            main.postDelayed(this,50);
        }
    };
    private long generation;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state); createControls("receiver");
        LinearLayout root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        controls.removeView(status); root.addView(status);
        controls.removeView(stageLine); root.addView(stageLine); root.addView(buildSasPanel());
        FrameLayout display=new FrameLayout(this); display.setBackgroundColor(Color.BLACK);
        video=new TextureView(this); video.setSurfaceTextureListener(this);
        display.addView(video,new FrameLayout.LayoutParams(-1,-1));
        cover=new TextView(this); cover.setText("합성 영상 대기"); cover.setTextColor(Color.WHITE);
        cover.setBackgroundColor(Color.BLACK); cover.setGravity(android.view.Gravity.CENTER);
        display.addView(cover,new FrameLayout.LayoutParams(-1,-1));
        root.addView(display,new LinearLayout.LayoutParams(-1,0,1));
        Spinner modes=new Spinner(this);
        modes.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,
                new String[]{"맞춤","채우기 · 일부 잘림","지정 영역 확대"}));
        modes.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onNothingSelected(AdapterView<?> parent) { }
            @Override public void onItemSelected(AdapterView<?> parent,View view,int position,long id) {
                mode=Geometry.Mode.values()[position]; transform();
            }
        });
        root.addView(modes);
        TextView address=text("Wi-Fi 연결 후 준비하세요");
        EditText host=input("휴대폰의 Wi-Fi 주소");
        LinearLayout advanced=advancedSection();
        moveInto(advanced,text("이 기기의 64자리 지문 (양쪽 모두 직접 입력할 때만)"));
        TextView fingerprint=moveInto(advanced,text("")); fingerprint.setTextIsSelectable(true);
        EditText peer=moveInto(advanced,input("휴대폰의 64자리 기기 확인 코드 (비우면 6자리 숫자 비교)"));
        button("기기 확인 준비",()->prepare(fingerprint,address));
        ScrollView settings=new ScrollView(this); settings.addView(controls);
        button("합성 시험 연결",()->{
            if(client!=null) return;
            try {
                if(identity==null||route==null||surface==null||!route.valid()) throw new IllegalStateException();
                String manual=peer.getText().toString().trim();
                if(!manual.isEmpty()) TlsIdentity.decodePin(manual);
                long current=++generation;
                client=new StreamClient(route,identity,manual.isEmpty()?null:manual,
                        code->main.post(()->{if(current==generation && client!=null) {showSas(code);message("두 화면의 6자리 숫자를 비교하세요");}}),
                        route.peer(host.getText().toString()),surface,diagnostics,
                        new StreamClient.Listener() {
                            @Override public void configured(int width,int height) {
                                main.post(()->{if(current==generation) {sourceWidth=width;sourceHeight=height;transform();}});
                            }
                            @Override public void epoch(long presentationUs) {
                                main.post(()->{if(current==generation) {presentationGate.begin(presentationUs);}});
                            }
                            @Override public void blackout() {main.post(()->{if(current==generation) hideVideo();});}
                            @Override public void ended() {main.post(()->{if(current==generation) endSession("STREAM_ENDED");});}
                        });
                watchRoute(); client.start(); settings.setVisibility(View.GONE); message("합성 영상 연결 중");
            } catch(Exception exception) {traceStartFailed(exception);endSession("START_FAILED");message("기기 확인 코드와 같은 Wi-Fi 주소를 확인하세요 · "+diagnostics.trace.line());}
        });
        slider("확대 중심 가로",50,value->{centerX=value/100f;transform();});
        slider("확대 중심 세로",50,value->{centerY=value/100f;transform();});
        slider("확대 배율",33,value->{zoom=1+3*value/100f;transform();});
        button("소켓 단절 시험",()->{if(client!=null) client.interruptSocket();});
        button("시험 중지",()->endSession("STOPPED"));
        button("진단 저장",this::saveDiagnostics);
        android.widget.Button toggle=new android.widget.Button(this); toggle.setText("연결 · 확대 설정");
        toggle.setOnClickListener(view->settings.setVisibility(settings.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE));
        root.addView(toggle); root.addView(settings,new LinearLayout.LayoutParams(-1, Math.round(220*getResources().getDisplayMetrics().density)));
        setContentView(root);
    }
    private interface SliderAction {void changed(int value);}
    private void slider(String label,int initial,SliderAction action) {
        text(label); SeekBar seek=new SeekBar(this); seek.setMax(100); seek.setProgress(initial);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
            @Override public void onProgressChanged(SeekBar bar,int progress,boolean fromUser) {action.changed(progress);}
        }); controls.addView(seek);
    }
    private void transform() {
        if(video==null||video.getWidth()==0||video.getHeight()==0) return;
        Geometry geometry=Geometry.calculate(sourceWidth,sourceHeight,video.getWidth(),video.getHeight(),mode,centerX,centerY,zoom);
        Matrix matrix=new Matrix();
        matrix.setScale(geometry.scale*sourceWidth/video.getWidth(),geometry.scale*sourceHeight/video.getHeight());
        matrix.postTranslate(geometry.translateX,geometry.translateY); video.setTransform(matrix);
    }
    private void hideVideo() {lastPresented=0;presentationGate.clear();if(cover!=null)cover.setVisibility(View.VISIBLE);}
    @Override protected void sasDecision(boolean match) { if(client!=null) client.sasDecision(match); }
    @Override protected void onTick() {
        if(client!=null) {
            status.setText("합성 수신 · 표시 프레임 "+diagnostics.frames+" · 인증 연결 "+diagnostics.connections);
        }
    }
    @Override protected void onStart() {super.onStart();main.post(freshnessCheck);}
    @Override protected void onStop() {main.removeCallbacks(freshnessCheck);super.onStop();}
    @Override protected void endSession(String reason) {
        traceEnd(reason); generation++; diagnostics.event(reason); hideSas();
        if(client!=null) {client.close();client=null;}
        hideVideo(); releaseIdentity(); message(endedMessage("기기 확인을 다시 준비하세요"));
    }
    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture,int width,int height) {surface=new Surface(texture);transform();}
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture,int width,int height) {diagnostics.resizes++;transform();}
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        endSession("SURFACE_DESTROYED"); if(surface!=null)surface.release();surface=null;return true;
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {
        long timestamp=texture.getTimestamp();
        if(client!=null && !presentationGate.accept(timestamp)) diagnostics.flow.droppedStale(SystemClock.elapsedRealtime());
        else if(client!=null) {
            lastPresented=SystemClock.elapsedRealtime();diagnostics.frames++;cover.setVisibility(View.GONE);
        }
    }
}
