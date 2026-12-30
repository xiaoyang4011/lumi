package home.tvprobe;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import home.tvvoice.R;

/** Foreground only during an authenticated, visible, user-held voice gesture. */
public final class QuickMicService extends Service {
    private static final String CHANNEL="lumi.held.voice";
    private QuickVoice owner;

    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        QuickVoice next=QuickVoice.awaitingMic(intent==null?null:intent.getStringExtra("request"));
        if (next==null) {
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        owner=next;
        try {
            NotificationChannel channel=new NotificationChannel(CHANNEL,"遥控器收音",NotificationManager.IMPORTANCE_LOW);
            channel.setSound(null,null);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
            Notification n=new Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.mark)
                    .setContentTitle("Lumi · 正在使用遥控器麦克风")
                    .setContentText("松开语音键发送，按返回取消")
                    .setCategory(Notification.CATEGORY_SERVICE).setOngoing(true).setOnlyAlertOnce(true)
                    .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_DEFERRED).build();
            startForeground(72,n,ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            owner.startMic();
        } catch (RuntimeException e) {
            next.micUnavailable();
            stopSelfResult(startId);
        }
        return START_NOT_STICKY;
    }
    @Override public void onDestroy() {
        if (owner!=null) owner.micUnavailable();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
