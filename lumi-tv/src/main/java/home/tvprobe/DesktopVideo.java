package home.tvprobe;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.view.Surface;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** One visit, one hardware decoder. The compressed stream never becomes a Java bitmap. */
final class DesktopVideo implements AutoCloseable {
    static final int MAX_PACKET=3_000_000;
    private static final int MAGIC=0x4c323634; // L264
    interface Output {
        void decoded(int width,int height);
        void failed();
    }
    private final Output output;
    private final Surface surface;
    private final HandlerThread loop=new HandlerThread("lumi-avc");
    private final ArrayBlockingQueue<Integer> inputs=new ArrayBlockingQueue<>(32);
    private int width,height;
    private MediaCodec decoder;
    private volatile boolean failed,closed;

    DesktopVideo(Surface surface,Output output) {
        this.surface=surface;
        this.output=output;
    }

    static boolean isVideo(byte[] bytes,int len) {
        return len>=12 && ByteBuffer.wrap(bytes,0,4).getInt()==MAGIC;
    }

    private final MediaCodec.Callback events=new MediaCodec.Callback() {
        @Override public void onInputBufferAvailable(MediaCodec codec,int slot) {
            if (!closed && !inputs.offer(slot)) fail();
        }
        @Override public void onOutputBufferAvailable(MediaCodec codec,int slot,MediaCodec.BufferInfo info) {
            if (closed) return;
            try {
                boolean show=(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0 && info.size>0;
                codec.releaseOutputBuffer(slot,show);
                if (show && !closed) output.decoded(width,height);
            } catch (IllegalStateException bad) { fail(); }
        }
        @Override public void onError(MediaCodec codec,MediaCodec.CodecException error) { fail(); }
        @Override public void onOutputFormatChanged(MediaCodec codec,MediaFormat next) { }
    };
    private void fail() {
        if (closed || failed) return;
        failed=true;
        output.failed();
    }
    private void configure(int w,int h,ByteBuffer sps,ByteBuffer pps) throws IOException {
        if (surface==null || !surface.isValid()) throw new IOException("no surface");
        width=w; height=h;
        String mime=MediaFormat.MIMETYPE_VIDEO_AVC;
        MediaFormat fmt=MediaFormat.createVideoFormat(mime,w,h);
        MediaCodecInfo selected=null;
        for (MediaCodecInfo info:new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (info.isEncoder() || !info.isHardwareAccelerated() || info.isAlias()) continue;
            try {
                if (info.getCapabilitiesForType(mime).isFormatSupported(fmt)) { selected=info; break; }
            } catch (IllegalArgumentException ignored) { }
        }
        if (selected==null) throw new IOException("no hardware AVC");
        if (selected.getCapabilitiesForType(mime).isFeatureSupported(
                MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency))
            fmt.setInteger(MediaFormat.KEY_LOW_LATENCY,1);
        fmt.setInteger(MediaFormat.KEY_PRIORITY,0);
        fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,MAX_PACKET);
        fmt.setByteBuffer("csd-0",sps);
        fmt.setByteBuffer("csd-1",pps);
        loop.start();
        decoder=MediaCodec.createByCodecName(selected.getName());
        decoder.setCallback(events,new Handler(loop.getLooper()));
        decoder.configure(fmt,surface,null,0);
        decoder.start();
    }
    private static ByteBuffer parameter(byte[] bytes,int start,int size,int type) throws IOException {
        if (size<5 || size>4096 || ByteBuffer.wrap(bytes,start,4).getInt()!=1 ||
                (bytes[start+4]&31)!=type) throw new IOException("invalid AVC parameter");
        // The packet buffer is reused by the reader. Only the two small CSDs are retained.
        ByteBuffer result=ByteBuffer.allocate(size);
        result.put(bytes,start,size);
        result.flip();
        return result;
    }

    void submit(byte[] bytes,int len) throws IOException,InterruptedException {
        if (failed || closed || len>MAX_PACKET || !isVideo(bytes,len)) throw new IOException("invalid AVC");
        ByteBuffer head=ByteBuffer.wrap(bytes,0,len);
        head.position(4);
        int w=head.getShort()&65535,h=head.getShort()&65535;
        int a=head.getShort()&65535,b=head.getShort()&65535;
        int offset=12+a+b;
        if (Math.min(w,h)<64 || Math.max(w,h)>3840 || Math.min(w,h)>2160 ||
                ((w|h)&1)!=0 || offset>len-5 || head.getInt(offset)!=1 ||
                (a==0)!=(b==0)) throw new IOException("invalid AVC header");
        if (decoder==null) {
            configure(w,h,parameter(bytes,12,a,7),parameter(bytes,12+a,b,8));
        } else if (w!=width || h!=height) throw new IOException("size changed");
        Integer slot=inputs.poll(600,TimeUnit.MILLISECONDS);
        if (slot==null || failed) throw new IOException("decoder stalled");
        ByteBuffer data=decoder.getInputBuffer(slot);
        if (data==null || data.capacity()<len-offset) throw new IOException("frame too large");
        data.clear();
        data.put(bytes,offset,len-offset);
        decoder.queueInputBuffer(slot,0,len-offset,SystemClock.elapsedRealtimeNanos()/1000,0);
    }
    @Override public void close() {
        closed=true;
        if (decoder!=null) {
            try { decoder.release(); } catch (IllegalStateException ignored) {}
        }
        loop.quitSafely();
        inputs.clear();
    }
}
