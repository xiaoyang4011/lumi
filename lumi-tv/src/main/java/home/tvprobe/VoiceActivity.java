package home.tvprobe;

import home.tvvoice.R;

import android.Manifest;
import android.app.Activity;
import android.provider.Settings;
import android.app.role.RoleManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioDeviceInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;
import static home.tvprobe.VoiceUi.*;
import static home.tvprobe.VoiceUi.Symbol.*;
import static home.tvprobe.VoiceSphere.Mode.*;

public final class VoiceActivity extends Activity {
    enum State { READY, RECORDING, TRANSCRIBING, PREVIEW, THINKING, ANSWER, ERROR }
    private static final int MIC = 31, ROLE = 32;
    private static final long HOLD_MS = 420;
    private final Handler main = new Handler(Looper.getMainLooper());
    private ThreadUi threads;
    private boolean enteringNotice;
    private String voiceTarget="";
    private MicInput mic;
    private RemoteMic remote;
    private RemoteProfile checkingProfile;
    private RemoteProfile trial;
    private QuickVoice inFlight;
    private SpokenReply playback;
    private boolean fromVoice, awaitingKey, testing;
    private long voicePress, voiceUntil, lastEnd;
    private final Runnable checkVoice = this::maybeStartVoice;
    private State state = State.READY;
    private State pressedIn;
    private boolean resumed, assistantEntry, held, startedWithHold;
    private int key = -1;
    private long deadline;
    private String id = "", text = "", question = "";
    private AudioDeviceInfo preferred;
    private FrameLayout host;
    private VoicePage screen;
    private Pill action, second;
    private TextView body;
    private CharSequence answerText="";
    private final Runnable longPress = () -> {
        if (resumed && held && ready() && permission() && BridgeProvider.connected()) {
            startedWithHold = true;
            begin();
        }
    };
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            if (!resumed) return;
            if (deadline != 0 && SystemClock.elapsedRealtime() >= deadline) {
                if (state == State.PREVIEW || state == State.TRANSCRIBING)
                    BridgeProvider.submit("cancel", id, null);
                if (state == State.ANSWER) { clear(); BridgeProvider.attach(VoiceActivity.this); }
                else fail(state == State.PREVIEW ? "预览已过期，文字没有发出。" : "等待超时，请检查 Mac 连接。");
            }
            update();
            main.postDelayed(this, state==State.RECORDING ? 70 : 350);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        assistantEntry = isAssistant(getIntent());
        threads=new ThreadUi(this);
        if (state==null && DirectLink.host()==null && !assistantEntry)
            startActivity(new Intent(this,PairActivity.class));
        if (state == null && SessionService.consume(getIntent())) {
            enteringNotice=TaskNotice.take() || BridgeProvider.needsReview;
            if (!enteringNotice) signalVoice();
        }
        mic = new MicInput(this::micChanged);
        host = new FrameLayout(this);
        host.setBackgroundColor(PAPER);
        setContentView(host);
        host.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            if (r > l && b > t && (screen == null || r-l != or-ol || b-t != ob-ot))
                host.post(this::build);
        });
    }

    private static boolean isAssistant(Intent intent) {
        return Intent.ACTION_ASSIST.equals(intent.getAction()) ||
                "android.intent.action.VOICE_ASSIST".equals(intent.getAction());
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        assistantEntry = isAssistant(intent);
        if (SessionService.consume(intent)) voiceKey();
        if (assistantEntry && action != null) action.requestFocus();
        update();
    }
    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (screen!=null) screen.sphere.running(true);
        boolean opening=QuickVoice.opening();
        inFlight=opening?QuickVoice.expand(this):null;
        if (inFlight==null) connectWorkspace(opening?TaskNotice.temporaryAnswer():null);
        if (enteringNotice) { enteringNotice=false; threads.openNotice(); }
        refresh.run();
        maybeStartVoice();
    }
    private void connectWorkspace(CharSequence answer) {
        BridgeProvider.attach(this);
        threads.resume();
        if (answer!=null) {
            answerText=answer;
            transition(State.ANSWER,180);
        }
    }
    void updateQuick() { if (resumed) update(); }
    void endQuick(String problem,CharSequence answer) {
        inFlight=null;
        if (!resumed) return;
        clear();
        connectWorkspace(answer);
        if (problem!=null) fail(problem);
    }
    @Override protected void onPause() {
        resumed = false;
        testing=false;
        checkingProfile=null;
        trial=null;
        if (inFlight!=null) {inFlight.leavePage();inFlight=null;}
        if (screen!=null) screen.sphere.running(false);
        threads.pause();
        awaitingKey = false;
        main.removeCallbacks(checkVoice);
        abortRemote();
        silence();
        resetPress();
        main.removeCallbacks(refresh);
        BridgeProvider.attach(null);
        mic.leave();
        clear();
        super.onPause();
    }
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (screen!=null) {
            screen.sphere.running(focus && resumed);
            float blur=screen.u*8;
            screen.setRenderEffect(!focus && threads.blocking() ?
                android.graphics.RenderEffect.createBlurEffect(blur,blur,android.graphics.Shader.TileMode.CLAMP) : null);
        }
        if (focus) {
            maybeStartVoice();
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN |
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY |
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        } else {
            resetPress();
            silence();
            if (inFlight!=null && inFlight.beforeSend()) QuickVoice.interrupt();
            if (state == State.RECORDING) {
                abortRemote();
                mic.leave();
                fail("收音已取消。请回到语音页后再试。");
            } else if (fromVoice && (state==State.TRANSCRIBING || state==State.PREVIEW)) {
                cancel();
            }
        }
    }
    private void build() {
        float u = Math.min(host.getWidth() / 960f, host.getHeight() / 540f);
        if (u <= 0 || isFinishing() || (screen != null && Math.abs(screen.u - u) < .001f)) return;
        host.removeAllViews();
        screen = new VoicePage(this,u,this::primary,this::secondary,threads::settings,this::more,
                this::openDesktop,this::returnToApp);
        action=screen.action;second=screen.second;body=screen.body;
        host.addView(screen,new FrameLayout.LayoutParams(px(u,960), px(u,540), Gravity.CENTER));
        screen.sphere.running(resumed);
        update();
        if (permission() && !awaitingKey && !threads.selected()) second.requestFocus();
        else action.requestFocus();
        maybeStartVoice();
    }
    boolean permission() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }
    private void openDesktop() {
        if (!resumed || !(ready() || (state==State.THINKING && threads.selected()))) return;
        TaskNotice.dismiss();
        silence();
        startActivity(new Intent(this,DesktopActivity.class));
    }
    private boolean canReturn() {
        return !awaitingKey && (ready() || (state==State.THINKING && threads.selected() && deadline==0));
    }
    private void returnToApp() {
        if (!resumed || !canReturn() || !hasWindowFocus() || threads.blocking()) return;
        if (getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()) return;
        resetPress();
        silence();
        TaskNotice.dismiss();
        finish();
    }
    private boolean ready() {
        return inFlight==null && (state == State.READY || state == State.ERROR || state == State.ANSWER);
    }
    boolean roleHeld() {
        try { return getSystemService(RoleManager.class).isRoleHeld(RoleManager.ROLE_ASSISTANT); }
        catch (RuntimeException ignored) { return false; }
    }
    private void update() {
        if (screen==null) return;
        boolean online=BridgeProvider.connected(), selected=threads.selected(), request=threads.pending();
        boolean answer=state==State.ANSWER, talking=state==State.RECORDING;
        boolean compact=!(state==State.READY && !selected || talking || state==State.TRANSCRIBING);
        boolean running=state==State.THINKING;
        boolean asking=request && (ready() || running);
        screen.connected(online);
        if (testing) {
            boolean waiting=state==State.TRANSCRIBING;
            String line=talking?(remote!=null && remote.routed?"正在听…":"正在接通遥控器…"):
                    waiting?"Mac 正在转写…":state==State.ERROR?text:
                    state==State.ANSWER?answerText.toString():"按住遥控器语音键，说一句话再松开";
            action.show(NONE,"");
            second.show(CLOSE,"结束自检");
            String checkTitle=trial==null?"遥控器语音自检":"新遥控器试收音";
            screen.content("test/"+state,false,"",line,
                    checkTitle+"   ·   仅在 Mac 转写，不发送到会话",state==State.ERROR,false);
            screen.sphere.setScene(talking?HEAR:waiting?THINK:REST,false,false,
                    remote==null?0:AudioLevel.percent(remote.db));
            screen.controls(false,false,false);
            screen.allowReturn(false);
            return;
        }
        if (inFlight!=null) {
            action.show(NONE,"");
            second.show(CLOSE,inFlight.beforeSend()?"取消":"返回");
            screen.content("quick/"+inFlight.status(),false,inFlight.thread(),inFlight.status(),
                    inFlight.caption(),false,false);
            screen.sphere.setScene(inFlight.listening()?HEAR:THINK,false,false,inFlight.volume());
            screen.controls(false,false,false);
            screen.allowReturn(false);
            return;
        }

        if (ready() && !asking) action.show(selected?INFO:Symbol.MIC,selected?"会话详情":"普通麦克风");
        if (ready() || (running && selected)) second.show(CHAT,selected?"切换会话":getString(R.string.select_conversation));
        String title="",help="";
        CharSequence message="";
        boolean reading=answer || (state==State.READY && selected && !request && !threads.busy()
                && threads.last().length()>0);
        String scene=state.name()+(selected?BridgeProvider.target:"")+(request?"?":"");
        switch (state) {
            case READY:
                if (selected) {
                    title=threads.title();
                    message=request?"有一项操作需要你确认":threads.busy()?threads.status():
                            threads.last().length()==0?"继续上次的对话":threads.last();
                    help=request?"查看详情后再选择，提醒收起不会提交":
                            threads.busy()?"可以继续看电视，任务完成后会提醒你":
                            "按住语音键说话，松开后自动发送";
                } else {
                    message=awaitingKey?"正在连接…":!online?"等待 Mac 连接":!permission()?"先允许使用麦克风":"想聊点什么？";
                    help=!online?"打开 Mac 上的 Lumi，检查局域网连接":!permission()?
                            "授权后就可以用遥控器说话":"按住遥控器语音键，松开后自动发送";
                }
                if (!permission()) action.show(Symbol.MIC,"允许使用麦克风");
                break;
            case RECORDING:
                message=remote!=null && !remote.routed?"正在接通遥控器…":"正在听…";
                help=remote!=null?"松开语音键发送，按返回取消":
                    (startedWithHold?"松开确定键结束":"再按确定键结束")+"   ·   普通麦克风";
                if (remote!=null) action.show(NONE,""); else action.show(STOP,"结束收音");
                second.show(CLOSE,"取消");
                break;
            case TRANSCRIBING:
                message="正在转写…";help="语音在 Mac 上处理";
                action.show(NONE,"");second.show(CLOSE,"取消");
                break;
            case PREVIEW:
                title=(selected?threads.title()+"    /    ":"")+"核对文字";
                message=text;
                help="确认后发送给 Codex";
                action.show(SEND,"发送");
                second.show(CLOSE,"放弃");
                break;
            case THINKING:
                title=request?"等待你的选择":selected?(deadline==0?"Mac 正在处理":"正在提交…"):"正在思考…";
                message=request?"有一项操作需要确认":question;
                help=request?"只有手动确认后才会提交":!selected?"回答将显示在这里":
                        deadline!=0?"请等 Mac 收到消息后再离开":"可以继续看电视，任务完成后会提醒你";
                if (!asking) action.show(NONE,"");
                if (!selected) second.show(CLOSE,"停止等待");
                break;
            case ANSWER:
                title=selected?threads.title():getString(R.string.app_name);
                message=answerText;
                help=playback!=null?"正在朗读，按返回停止":"按住语音键继续对话";
                break;
            case ERROR:
                title="暂时无法继续";message=text;
                help=fromVoice?"按住遥控器语音键重试":"请检查连接后再试";
                break;
        }
        if (asking) action.show(CHECK,"查看待确认事项");
        screen.content(scene,compact,title,message,help,state==State.ERROR || asking,reading);
        screen.sphere.setScene(talking?HEAR:running || state==State.TRANSCRIBING?THINK:
                answer && playback!=null?SPEAK:REST,compact,screen.tallReply(),
                talking?AudioLevel.percent(remote==null?mic.db():remote.db):0);
        screen.controls(ready() && !selected && permission(),screen.hasPages(),ready() || (running && selected));
        screen.allowReturn(canReturn());
    }

    void workspace(org.json.JSONObject msg) {
        if (!resumed) return;
        threads.receive(msg);
        update();
        if (threads.pending() && action!=null && !threads.blocking()) action.requestFocus();
    }
    void changedThread() {
        if (state!=State.RECORDING && state!=State.TRANSCRIBING && state!=State.PREVIEW) {
            silence();
            clear();
        }
    }
    void resetTemporary() { clear();BridgeProvider.attach(this); }
    private void more() {
        if (screen.hasPages()) { screen.advance(); update(); }
        else threads.settings();
    }
    private void transition(State next, int seconds) {
        state = next;
        deadline = seconds == 0 ? 0 : SystemClock.elapsedRealtime() + seconds*1000L;
        if (next!=State.ANSWER) answerText="";
        update();
        if (action!=null && resumed && next!=State.ANSWER && !threads.blocking()) {
            if (action.getVisibility()!=View.VISIBLE || (next==State.READY && !threads.selected() && permission()))
                second.requestFocus();
            else action.requestFocus();
        }
    }
    private void clear() {
        id = text = question = "";
        transition(State.READY, 0);
    }
    private void fail(String error) {
        id = question = "";
        text = error;
        transition(State.ERROR, 0);
    }
    private void silence() {
        if (playback != null) playback.stop();
        playback = null;
    }
    private void abortRemote() {
        if (remote != null) remote.cancel();
        remote = null;
        voicePress=0;
    }
    boolean checkingRemote() { return testing && resumed && hasWindowFocus() && !threads.blocking(); }
    RemoteProfile trialRemote() { return testing?trial:null; }
    void microphoneCheck() { microphoneCheck(null); }
    void microphoneCheck(RemoteProfile trial) {
        if (!ready() || !DirectLink.online()) { threads.tell("请先直连 Mac"); return; }
        if (!VoiceKeyService.enabled() || !roleHeld()) {threads.tell("请先开启默认助手和语音键优先");return;}
        if (!permission()) { requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO},MIC);return; }
        if (threads.pending() || threads.busy()) {threads.tell("当前会话有任务，请稍后再试");return;}
        silence();
        checkingProfile=null;
        this.trial=trial;
        testing=true;
        clear();
    }
    private void stopCheck() {
        awaitingKey=false;
        main.removeCallbacks(checkVoice);
        abortRemote();
        testing=false;
        checkingProfile=null;
        trial=null;
        clear();
    }
    void connectionLost() {
        if (!resumed) return;
        if (state==State.RECORDING || state==State.TRANSCRIBING || state==State.PREVIEW) {
            abortRemote();
            mic.leave();
            fail("连接已中断，本次语音未发送。");
        }
        threads.pause();
        BridgeProvider.attach(this);
        threads.resume();
    }
    void buttonLost() {
        if (remote==null || voicePress==0) return;
        abortRemote();
        fail("语音键连接断开，本次未发送。");
    }
    void buttonEdge(long press,long stamp) {
        if (remote==null || voicePress==0) return;
        if (-press==voicePress) { buttonLost();return; }
        if (press!=voicePress) return;
        voicePress=0;
        remote.release(stamp);
    }
    private void signalVoice() {
        awaitingKey = true;
        voiceUntil = SystemClock.elapsedRealtime() + 2100;
    }
    void voiceKey() {
        long now = SystemClock.elapsedRealtime();
        if (remote != null) return;
        if (threads.blocking()) return;
        boolean notice=TaskNotice.take();
        if (BridgeProvider.needsReview || threads.pending() || (notice && !hasWindowFocus())) {
            if (resumed) threads.openNotice(); else enteringNotice=true;
            return;
        }
        if (state == State.TRANSCRIBING || state == State.PREVIEW || state == State.THINKING || now - lastEnd < 720) return;
        signalVoice();
        maybeStartVoice();
    }
    private void maybeStartVoice() {
        if (!awaitingKey || screen == null || !resumed || !hasWindowFocus()) return;
        main.removeCallbacks(checkVoice);
        if (SystemClock.elapsedRealtime() > voiceUntil) {
            awaitingKey = false;
            fail(!BridgeProvider.connected()?"没有及时连接 Mac，请重新按住语音键。":
                    threads.isSyncing()?"会话还在同步，请稍后重新按住语音键。":"未检测到按住语音键，请重新按住。");
            return;
        }
        // On cold launch the assistant can arrive before the Mac's first context.
        // Bind the press to the actual destination, never an uninitialized target.
        if (!BridgeProvider.connected() || (BridgeProvider.target.isEmpty() && threads.isSyncing())) {
            main.postDelayed(checkVoice, 50);
            return;
        }
        VoiceButton.Press press=BridgeProvider.claimButton(testing);
        if (press==null) {main.postDelayed(checkVoice,50);return;}
        awaitingKey = false;
        if (!permission()) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC);
            return;
        }
        if (getSystemService(android.app.KeyguardManager.class).isKeyguardLocked()) return;
        if (threads.pending()) {threads.inspect(); return;}
        if (threads.busy() && !threads.isSyncing()) {threads.inspect(); return;}
        voiceTarget=BridgeProvider.target;
        if (state == State.PREVIEW) BridgeProvider.submit("cancel", id, null);
        resetPress();
        silence();
        mic.leave();
        fromVoice = true;
        voicePress=press.time;
        checkingProfile=press.selfCheck?press.profile:null;
        id = BridgeProvider.uuid();
        question = text = "";
        remote = new RemoteMic(this,press,new RemoteMic.Listener() {
            @Override public void finished(MicInput.Clip clip, String problem) {
                remote = null;
                voicePress=0;
                lastEnd = SystemClock.elapsedRealtime();
                if (clip == null) { fail(problem); return; }
                transition(State.TRANSCRIBING, 45);
                BridgeProvider.submit(press.selfCheck?"micTest":"audio", id, clip);
            }
        });
        transition(State.RECORDING, 0);
        remote.start();
    }
    private void begin() {
        if (!resumed || !ready() || !hasWindowFocus()) return;
        if (threads.selected()) { threads.inspect();return; }
        voiceTarget=BridgeProvider.target;
        silence();
        fromVoice = false;
        awaitingKey = false;
        if (!permission()) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC);
            return;
        }
        if (!BridgeProvider.connected()) { fail("尚未连上 Mac，请检查 Mac 上的 Lumi 和局域网连接。"); return; }
        id = BridgeProvider.uuid();
        text = question = "";
        state = State.RECORDING;
        deadline = 0;
        mic.start(preferred);
    }
    private void micChanged() {
        if (!resumed || state != State.RECORDING) return;
        if (mic.recording()) { update(); return; }
        MicInput.Clip clip = mic.consumeClip();
        if (clip == null) { fail("请听到声音后再松开。  " + mic.info); return; }
        transition(State.TRANSCRIBING, 17);
        BridgeProvider.submit("audio", id, clip);
    }
    void receive(String target, String kind, org.json.JSONObject data, byte[] audio) {
        if (!resumed || id.isEmpty() || !target.equals(id)) return;
        String value=data.optString("value","");
        if (testing) {
            if (state!=State.TRANSCRIBING) return;
            if (kind.equals("micCheck")) {
                answerText=value;
                transition(State.ANSWER,0);
                RemoteProfile checked=checkingProfile;
                if (checked!=null && !checked.trialOnly() && !value.trim().isEmpty() &&
                        !RemoteSetup.allowed(this,checked,false)) {
                    threads.panel("遥控器自检   ·   "+checked.id,"确认是遥控器收到了这句话吗？",
                            value+"\n\n确认后，日常使用时松开语音键将直接发送到当前会话。可在「遥控器兼容性」中关闭。",
                            "暂不开启",null,"确认并启用",()->{
                                if (resumed && testing && checkingProfile==checked && state==State.ANSWER) {
                                    RemoteSetup.enable(this,checked);
                                    stopCheck();
                                    threads.tell("已启用该遥控器");
                                }
                            },false);
                }
            } else if (kind.equals("error")) fail(value);
            return;
        }
        if (kind.equals("accepted") && state==State.THINKING) { deadline=0; update(); return; }
        if (kind.equals("error") && (state == State.TRANSCRIBING || state == State.THINKING)) fail(value);
        else if (kind.equals("transcript") && state == State.TRANSCRIBING) {
            text = value.replaceAll("\\s+", " ").trim();
            if (text.isEmpty() || (!fromVoice && text.length()>80)) {
                BridgeProvider.submit("cancel", id, null);
                fail("请换一句短一些的话重试。");
                return;
            }
            if (fromVoice) submitText();
            else transition(State.PREVIEW,50);
        } else if (kind.equals("answer") && state == State.THINKING) {
            answerText=ReplyText.read(data);
            if (fromVoice && SpokenReply.enabled(this) && hasWindowFocus() && audio != null && audio.length >= 1600 && audio.length%2 == 0) {
                SpokenReply player = new SpokenReply();
                playback = player;
                player.start(audio, () -> { if (playback == player) { playback = null; update(); } });
            }
            transition(State.ANSWER, 180);
        }
    }

    private void primary() {
        if (testing) {stopCheck();return;}
        if (threads.pending() && (ready() || state==State.THINKING)) { threads.inspect(); return; }
        if (ready()) begin();
        else if (state == State.RECORDING) {
            if (remote != null) cancel();
            else mic.stop();
        }
        else if (state == State.PREVIEW) {
            if (!BridgeProvider.connected()) { fail("已断开连接，请重新说话。"); return; }
            if (body.getLayout() == null || body.getLineCount()==0 || body.getLayout().getEllipsisCount(body.getLineCount()-1) > 0) {
                BridgeProvider.submit("cancel", id, null);
                fail("转写过长，请分两次说。");
                return;
            }
            submitText();
        }
    }
    private void submitText() {
        if (testing) return;
        if (!resumed || !hasWindowFocus() || !BridgeProvider.connected() || !voiceTarget.equals(BridgeProvider.target)
                || threads.isSyncing() || threads.pending() || threads.busy() || BridgeProvider.needsReview) {
            BridgeProvider.submit("cancel",id,null);
            fail("会话有变化或正在处理，本次未发送。请核对后重试。");
            return;
        }
        question=text;
        transition(State.THINKING,86);
        BridgeProvider.submit(fromVoice && SpokenReply.enabled(this) ? "approveVoice" : "approve",id,null);
    }
    private void secondary() {
        if (testing) {stopCheck();return;}
        resetPress();
        if (inFlight!=null) {onBackPressed();return;}
        if (ready() || (state==State.THINKING && threads.selected())) {
            silence();
            threads.list(0);
        } else cancel();
    }
    void inputChoice() {
        AudioDeviceInfo[] devices = MicInput.inputs(this);
        String[] names = new String[devices.length + 1];
        names[0] = "系统自动选择";
        for (int i = 0; i < devices.length; i++) names[i+1] = MicInput.label(devices[i]);
        threads.options("选择收音设备",names,null,i->{
            preferred = i == 0 ? null : devices[i-1];
            clear();
        });
    }
    private void cancel() {
        resetPress();
        if (state == State.RECORDING) { abortRemote(); mic.leave(); }
        else if (state == State.THINKING) BridgeProvider.attach(this);
        else BridgeProvider.submit("cancel", id, null);
        clear();
    }
    @Override public void onBackPressed() {
        if (testing) {stopCheck();return;}
        if (inFlight!=null) {
            if (!QuickVoice.cancelBeforeSend()) finish();
            return;
        }
        if (state==State.RECORDING || state==State.TRANSCRIBING || state==State.PREVIEW) {
            TaskNotice.dismiss();
            cancel();
            return;
        }
        if (TaskNotice.take()) return;
        if (playback != null) { silence(); update(); }
        else if (state==State.THINKING && threads.selected()) finish();
        else if (!ready()) cancel();
        else finish();
    }

    private void resetPress() {
        main.removeCallbacks(longPress);
        pressedIn = null;
        held = startedWithHold = false;
        key = -1;
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        // The system assistant launch can synthesize a key-up while the user is
        // still speaking. Only the paired physical button stream can end a press.
        if (code != KeyEvent.KEYCODE_DPAD_CENTER && code != KeyEvent.KEYCODE_ENTER &&
                code != KeyEvent.KEYCODE_NUMPAD_ENTER) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            if (held) return true;
            if (action == null || !action.hasFocus()) return super.dispatchKeyEvent(e);
            if (e.getRepeatCount() != 0) return true;
            held = true;
            key = code;
            pressedIn = state;
            if (ready() && !threads.selected() && permission() && BridgeProvider.connected()) main.postDelayed(longPress, HOLD_MS);
            return true;
        }
        if (e.getAction() == KeyEvent.ACTION_UP && code == key && held) {
            boolean ptt = startedWithHold;
            boolean sameStep = pressedIn == state;
            resetPress();
            if (e.isCanceled()) {
                if (ptt && state == State.RECORDING) cancel();
            } else if (ptt) {
                // If the 10s bound already stopped capture, releasing must NOT approve the transcript.
                if (state == State.RECORDING) mic.stop();
            } else if (sameStep && action.hasFocus()) primary();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    void chooseRole() {
        if (!ready()) return;
        if (roleHeld()) { defaults(); return; }
        threads.panel("默认助手","使用原装遥控器语音键",
            "选择 "+getString(R.string.app_name)+" 后，原来的语音搜索可能会改变。可在系统的默认应用设置中恢复原助手。",
            "暂不更换",null,"打开系统选择",()->{
                RoleManager rm=getSystemService(RoleManager.class);
                try {
                    if (rm!=null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                        startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT),ROLE);
                    } else defaults();
                } catch (RuntimeException ignored) {defaults();}
            },false);
    }
    private void defaults() {
        try { startActivity(new Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)); }
        catch (ActivityNotFoundException | SecurityException ignored) {
            Toast.makeText(this, "系统未开放助手选择。仍可使用确定键对话。", Toast.LENGTH_LONG).show();
        }
    }
    @Override public void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == ROLE) {
            if (roleHeld()) Toast.makeText(this, "已设为助手。先回到主页，试按语音键。", Toast.LENGTH_LONG).show();
            else threads.panel("默认助手","默认助手没有更改",
                    "可在系统的默认应用里查看数字助理设置。","返回",null,"查看默认应用",this::defaults,false);
        }
    }
    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] result) {
        super.onRequestPermissionsResult(code, permissions, result);
        if (code == MIC && !permission()) Toast.makeText(this, "请在应用权限里允许使用麦克风。", Toast.LENGTH_LONG).show();
    }
}
