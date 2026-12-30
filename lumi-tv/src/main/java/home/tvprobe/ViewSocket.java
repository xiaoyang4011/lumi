package home.tvprobe;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import okio.Buffer;
import okio.ByteString;
import org.json.JSONObject;

/** Independent decoder credit. Bound compressed backlog and end the visit on focus loss. */
final class ViewSocket extends LanSocket {
    private final String visit;
    private final DesktopActivity owner;
    private final boolean video;
    private final Frames input=new Frames();
    private volatile DesktopReader reader;

    ViewSocket(DirectLink.Host host,String visit,DesktopActivity owner,boolean video) {
        super(host,"/v1/view");
        this.visit=visit;
        this.owner=owner;
        this.video=video;
    }
    @Override void state(String state,JSONObject msg) throws Exception {
        if (state.equals("visit")) send(new JSONObject().put("desktop",visit));
        else if (state.equals("stream") && reader==null) reader=owner.startReader(visit,input);
        else throw new IOException();
    }
    @Override void packet(ByteString bytes) throws IOException {
        if (bytes.size()<8 || bytes.size()>DesktopVideo.MAX_PACKET+8 || !input.frames.offer(bytes))
            throw new IOException();
    }
    @Override void disconnected() { input.frames.offer(ByteString.EMPTY); }
    void stream() {
        connect();
        try {
            for (int i=0;i<100 && !ended() && reader==null;i++) Thread.sleep(50);
            while (!ended() && reader!=null && owner.isCurrent(reader) && DirectLink.online()) {
                if (!send(ByteString.of(ByteBuffer.allocate(8).putInt(0x4c554d49)
                        .putInt(owner.frames).array()))) break;
                Thread.sleep(video?32:82);
            }
        } catch(InterruptedException ignored) {
        } finally { close(); }
    }
    private final class Frames extends InputStream {
        final ArrayBlockingQueue<ByteString> frames=new ArrayBlockingQueue<>(5);
        private final Buffer current=new Buffer();
        @Override public int read() throws IOException {
            byte[] temp=new byte[1];
            return read(temp,0,1)==1?temp[0]&255:-1;
        }
        @Override public int read(byte[] data,int off,int len) throws IOException {
            if (ended()) return -1;
            try {
                if (current.exhausted()) {
                    ByteString next=frames.poll(5,TimeUnit.SECONDS);
                    if (next==null || next.size()==0) return -1;
                    current.write(next);
                }
                return current.read(data,off,len);
            } catch(InterruptedException error) {throw new IOException(error);}
        }
        @Override public void close() { ViewSocket.this.close(); }
    }
}
