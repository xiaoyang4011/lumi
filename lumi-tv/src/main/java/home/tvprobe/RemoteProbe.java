package home.tvprobe;

import android.os.Build;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.View;
import android.widget.TextView;

/** Foreground-only key check. The attached sheet owns all state, never the bridge or recorder. */
final class RemoteProbe implements View.OnAttachStateChangeListener {
    private static RemoteProbe active;
    private final TextView status, hardware, result;
    private int deviceId=-1, scan, code;
    private long time;
    private RemoteProfile trial;

    RemoteProbe(TextView status, TextView hardware, TextView result) {
        this.status=status;
        this.hardware=hardware;
        this.result=result;
        status.addOnAttachStateChangeListener(this);
    }

    @Override public void onViewAttachedToWindow(View v) { active=this; }
    @Override public void onViewDetachedFromWindow(View v) {
        if (active==this) active=null;
    }

    static boolean observe(KeyEvent event) {
        RemoteProbe observer=active;
        if (observer==null || !observer.status.hasWindowFocus()) return false;
        int key=event.getKeyCode(), scan=event.getScanCode();
        if (!RemoteProfile.voiceCode(key) && scan!=RemoteKeyGate.SONY_MIC_SCAN) return false;
        return observer.show(event,scan,key);
    }

    private boolean show(KeyEvent event, int scan, int code) {
        if (event.getAction()==KeyEvent.ACTION_UP) {
            if (deviceId<0 || deviceId!=event.getDeviceId() || event.getDownTime()!=time ||
                    scan!=this.scan || code!=this.code) return false;
            deviceId=-1;
            status.setText(event.isCanceled()?"按键被系统取消，请重试":"已收到按下和松手事件");
            InputDevice device=event.getDevice();
            if (!event.isCanceled() && device!=null && RemoteSetup.find(device)==null) {
                trial=RemoteProfile.trial(Build.MANUFACTURER,Build.MODEL,Build.VERSION.SDK_INT,
                        device.isVirtual(),device.getName(),device.getVendorId(),device.getProductId(),
                        scan,code,event.getEventTime()-time);
                result.setText(trial==null?"暂不支持试用，请检查按住时长和设备信息":
                        "可以试收音   ·   仅做自检，不启用日常发送");
            }
            return true;
        }
        if (event.getAction()!=KeyEvent.ACTION_DOWN || event.isCanceled()) return false;
        InputDevice device=event.getDevice();
        if (device==null || device.isVirtual()) return false;
        RemoteProfile profile=RemoteSetup.find(device);
        if (!RemoteProfile.voiceCode(code) && profile!=RemoteProfile.SONY) return false;
        if (event.getRepeatCount()>0) return deviceId==event.getDeviceId() && time==event.getDownTime();
        trial=null;
        deviceId=event.getDeviceId();
        time=event.getDownTime();
        this.scan=scan;
        this.code=code;
        status.setText("已收到按下，请松开语音键");
        hardware.setText(device.getName()+"    VID "+device.getVendorId()+"    PID "+device.getProductId()+
                "\nscanCode "+scan+"    keyCode "+code);
        if (profile==null || !profile.voice(scan,code)) {
            result.setText("暂无匹配配置，可按贡献指南提交机型信息");
        } else if (profile==RemoteProfile.SONY) {
            result.setText("已匹配索尼内置配置，原有设置保持不变");
        } else {
            result.setText(profile.id+(RemoteSetup.allowed(status.getContext(),profile,false)
                    ?"  ·  已启用":"  ·  请先完成语音自检"));
        }
        return true;
    }

    RemoteProfile trial() { return trial; }

    static String tv() {
        return Build.MANUFACTURER+"   /   "+Build.MODEL+"   ·   API "+Build.VERSION.SDK_INT;
    }
}
