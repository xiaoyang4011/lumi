package home.tvprobe;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.view.InputDevice;

/** Android boundary for the offline catalogue. No network, discovery or changes to system settings. */
final class RemoteSetup {
    static RemoteProfile find(InputDevice device) {
        return find(device,null);
    }

    static RemoteProfile find(InputDevice device, RemoteProfile trial) {
        if (device == null) return null;
        RemoteProfile match=RemoteProfile.find(BundledRemotes.ALL, Build.MANUFACTURER, Build.MODEL,
                Build.VERSION.SDK_INT, device.isVirtual(), device.getName(),
                device.getVendorId(), device.getProductId());
        if (match!=null || trial==null || !trial.trialOnly()) return match;
        return RemoteProfile.find(new RemoteProfile[]{trial}, Build.MANUFACTURER, Build.MODEL,
                Build.VERSION.SDK_INT, device.isVirtual(), device.getName(),
                device.getVendorId(), device.getProductId());
    }

    private static SharedPreferences storage(Context context) {
        return context.getSharedPreferences("remote-checks", Context.MODE_PRIVATE);
    }

    static boolean allowed(Context context, RemoteProfile profile, boolean selfCheck) {
        if (profile == null) return false;
        if (profile == RemoteProfile.SONY) return true;
        return profile.allowed(selfCheck, Build.FINGERPRINT, storage(context).getString(profile.id, ""));
    }

    static void enable(Context context, RemoteProfile checked) {
        if (checked == RemoteProfile.SONY || checked.trialOnly()) return;
        storage(context).edit().putString(checked.id, checked.activation(Build.FINGERPRINT)).apply();
    }

    static void reset(Context context) {
        storage(context).edit().clear().apply();
    }
}
