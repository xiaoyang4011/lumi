package home.tvprobe;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.util.Collections;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import okhttp3.*;
import okio.ByteString;
import org.json.JSONObject;

/** One pinned, independently authenticated socket. Discovery cannot authorize a peer. */
abstract class LanSocket extends WebSocketListener implements AutoCloseable {
    private static final String ALIAS="lumi-client-v1";
    private static final OkHttpClient BASE=new OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY).retryOnConnectionFailure(false).followRedirects(false)
            .followSslRedirects(false).connectTimeout(4,TimeUnit.SECONDS)
            .writeTimeout(8,TimeUnit.SECONDS).pingInterval(6,TimeUnit.SECONDS).build();
    final DirectLink.Host host;
    private final String path;
    private volatile WebSocket wire;
    private volatile boolean ended;
    private String nonce,key;
    private int stage;
    String code;

    LanSocket(DirectLink.Host host,String path) { this.host=host; this.path=path; }

    private static KeyStore store() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return store;
    }
    static synchronized String identity() throws Exception {
        KeyStore store=store();
        if (!store.containsAlias(ALIAS)) {
            KeyPairGenerator gen=KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore");
            gen.initialize(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_SIGN)
                    .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                    .setDigests(KeyProperties.DIGEST_SHA256).build());
            gen.generateKeyPair();
        }
        return b64(store.getCertificate(ALIAS).getPublicKey().getEncoded());
    }
    static synchronized void forget() throws Exception { store().deleteEntry(ALIAS); }

    static String b64(byte[] data) { return Base64.encodeToString(data,Base64.NO_WRAP); }
    static byte[] ascii(String s) { return s.getBytes(StandardCharsets.US_ASCII); }
    static byte[] hash(byte[] b) throws Exception { return MessageDigest.getInstance("SHA-256").digest(b); }
    static String hex(byte[] bytes) { return ByteString.of(bytes).hex(); }

    private static final class Pin implements X509TrustManager {
        final String pin;
        Pin(String pin) { this.pin=pin; }
        public void checkClientTrusted(X509Certificate[] chain,String auth) throws CertificateException {
            throw new CertificateException();
        }
        public void checkServerTrusted(X509Certificate[] chain,String auth) throws CertificateException {
            try {
                if (chain==null || chain.length==0 || !pin.equals(hex(hash(chain[0].getEncoded()))))
                    throw new CertificateException("identity changed");
                chain[0].checkValidity();
            } catch(Exception bad) { throw new CertificateException(bad); }
        }
        public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
    }
    final void connect() {
        try {
            Pin trust=new Pin(host.pin);
            SSLContext ctx=SSLContext.getInstance("TLS");
            ctx.init(null,new TrustManager[]{trust},null);
            InetAddress ip=InetAddress.getByName(host.ip);
            if (!ip.isSiteLocalAddress()) throw new IOException();
            OkHttpClient client=BASE.newBuilder().sslSocketFactory(ctx.getSocketFactory(),trust)
                    .dns(name->Collections.singletonList(ip)).build();
            Request req=new Request.Builder().url("wss://lumi.local:"+host.port+path).build();
            WebSocket w=client.newWebSocket(req,this);
            wire=w;
            if (ended) w.cancel();
        } catch(Exception invalid) { close(); }
    }
    @Override public final void onOpen(WebSocket w,Response response) {
        if (ended) { w.cancel();return; }
        wire=w;
        try {
            key=identity();
            byte[] secret=new byte[32];
            new SecureRandom().nextBytes(secret);
            nonce=hex(secret);
            send(new JSONObject().put("key",key).put("commit",hex(hash(ascii(nonce)))));
        } catch(Exception error) { close(); }
    }
    @Override public final void onMessage(WebSocket w,String text) {
        if (ended) return;
        try {
            if (text.length()>2048) throw new IOException();
            JSONObject msg=new JSONObject(text);
            String state=msg.getString("state");
            if (stage==0 && state.equals("challenge")) {
                String challenge=msg.getString("nonce");
                if (!challenge.matches("[0-9a-f]{64}")) throw new IOException();
                byte[] bytes=ascii("lumi-v1\n"+path+"\n"+host.pin+"\n"+key+"\n"+challenge+"\n"+nonce);
                Signature signer=Signature.getInstance("SHA256withECDSA");
                signer.initSign((PrivateKey)store().getKey(ALIAS,null));
                signer.update(bytes);
                long n=java.nio.ByteBuffer.wrap(hash(bytes)).getInt()&0xffffffffL;
                code=String.format(Locale.ROOT,"%06d",n%1000000L);
                stage=1;
                send(new JSONObject().put("nonce",nonce).put("sig",b64(signer.sign())));
            } else if (state.equals("closed") || state.equals("revoked")) {
                rejected(state);
                close();
            } else if (stage>0) {
                stage=2;
                state(state,msg);
            } else close();
        } catch(Exception bad) { close(); }
    }
    @Override public final void onMessage(WebSocket w,ByteString b) {
        if (ended) return;
        try {
            if (stage!=2) throw new IOException();
            packet(b);
        } catch(Exception invalid) { close(); }
    }
    void rejected(String reason) {}
    void packet(ByteString data) throws Exception { throw new IOException(); }
    abstract void state(String state, JSONObject msg) throws Exception;
    abstract void disconnected();
    final void send(JSONObject obj) throws IOException {
        if (ended || !wire.send(obj.toString())) throw new IOException();
    }
    final boolean send(ByteString b) {return !ended && wire.queueSize()<4194304 && wire.send(b);}
    final boolean ended() { return ended; }
    @Override public final void onClosing(WebSocket w,int c,String msg) {w.close(c,null);}
    @Override public final void onClosed(WebSocket w,int c,String msg) {close();}
    @Override public final void onFailure(WebSocket w,Throwable t,Response response) {close();}
    @Override public final void close() {
        synchronized(this) {
            if (ended) return;
            ended=true;
        }
        if (wire!=null) wire.cancel();
        disconnected();
    }
}
