package home.tvprobe;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.Surface;
import android.view.SurfaceHolder;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Owns one stream pipe. Its callbacks belong to this reader and never outlive a visit. */
final class DesktopReader implements Runnable {
    interface Sink {
        void frame(DesktopReader sender,int status,int displays,Bitmap still,int width,int height);
        void fallback(DesktopReader sender);
    }
    static final class Target implements SurfaceHolder.Callback {
        private final CountDownLatch ready=new CountDownLatch(1);
        private volatile Surface surface;
        @Override public void surfaceCreated(SurfaceHolder holder) {
            surface=holder.getSurface();
            ready.countDown();
        }
        @Override public void surfaceDestroyed(SurfaceHolder holder) { surface=null; }
        @Override public void surfaceChanged(SurfaceHolder holder,int type,int width,int height) {}
        Surface await() throws InterruptedException {
            return ready.await(1,TimeUnit.SECONDS)?surface:null;
        }
    }

    private final Sink sink;
    private final Target target;
    private final java.io.InputStream stream;
    private volatile boolean cancelled;
    private volatile boolean blocked;
    volatile boolean finished;
    private volatile int displays=1;

    DesktopReader(java.io.InputStream input,Target target,Sink sink) {
        this.stream=input;
        this.target=target;
        this.sink=sink;
    }

    void cancel() {
        cancelled=true;
        try { stream.close(); } catch (IOException ignored) {}
    }
    private final DesktopVideo.Output events=new DesktopVideo.Output() {
        @Override public void decoded(int width,int height) {
            if (!cancelled && !blocked) sink.frame(DesktopReader.this,1,displays,null,width,height);
        }
        @Override public void failed() {
            if (!cancelled) sink.fallback(DesktopReader.this);
        }
    };

    @Override public void run() {
        DesktopVideo video=null;
        byte[] bytes=new byte[65536];
        BitmapFactory.Options opt=new BitmapFactory.Options();
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(
                stream,65536))) {
            while (!cancelled) {
                int size=in.readInt(), count=in.readInt();
                if(size< -5 || size>DesktopVideo.MAX_PACKET || count<1 || count>64)break;
                displays=count;
                if(size<=0) {
                    if(size<0) {
                        blocked=true;
                        if(video!=null) {video.close();video=null;}
                    }
                    sink.frame(this,size,count,null,0,0);
                    continue;
                }
                if(bytes.length<size) bytes=new byte[Math.min(DesktopVideo.MAX_PACKET,size+65536)];
                in.readFully(bytes,0,size);
                if(cancelled)break;
                blocked=false;
                if (DesktopVideo.isVideo(bytes,size)) {
                    if(target==null)break;
                    try {
                        if(video==null) video=new DesktopVideo(target.await(),events);
                        video.submit(bytes,size);
                    } catch (IOException | RuntimeException unsupported) {
                        if(!cancelled) sink.fallback(this);
                        break;
                    }
                } else {
                    if (video!=null) break;
                    opt.inJustDecodeBounds=true;
                    BitmapFactory.decodeByteArray(bytes,0,size,opt);
                    if(opt.outWidth<1 || opt.outWidth>2048 || opt.outHeight<1 || opt.outHeight>2048 ||
                       !"image/jpeg".equals(opt.outMimeType))break;
                    opt.inJustDecodeBounds=false;
                    Bitmap still=BitmapFactory.decodeByteArray(bytes,0,size,opt);
                    if(still==null) break;
                    sink.frame(this,size,count,still,0,0);
                }
            }
        } catch(IOException | InterruptedException ignored) {
            // Handled by the active visit's heartbeat and timeout.
        } finally {
            finished=true;
            if(video!=null)video.close();
        }
    }
}
