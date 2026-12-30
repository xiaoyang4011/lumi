package home.tvprobe;

/** Reconnect the independent desktop stream only while this visit is active. */
final class DesktopChannel implements AutoCloseable, Runnable {
    private final DesktopActivity owner;
    private final String nonce;
    private final boolean video;
    private volatile boolean closed;
    private volatile ViewSocket remote;

    DesktopChannel(DesktopActivity owner,String nonce,boolean video) {
        this.owner=owner;
        this.nonce=nonce;
        this.video=video;
    }

    @Override public void run() {
        while (!closed) {
            DirectLink.Host host=DirectLink.host();
            if (host==null || !DirectLink.online()) break;
            ViewSocket socket=new ViewSocket(host,nonce,owner,video);
            remote=socket;
            if (closed) break;
            socket.stream();
            if (!closed) android.os.SystemClock.sleep(350);
        }
    }

    @Override public void close() {
        closed=true;
        ViewSocket view=remote;
        if (view!=null) view.close();
    }
}
