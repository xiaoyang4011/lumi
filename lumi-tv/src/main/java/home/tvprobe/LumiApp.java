package home.tvprobe;

import android.app.Application;

/** Start the paired connection for every entry point, including the system assistant. */
public final class LumiApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        BridgeProvider.start(this);
    }
}
