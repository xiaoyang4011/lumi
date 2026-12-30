package home.tvprobe;

/** A hardware match never grants microphone access. Only reviewed, compiled rules live here. */
final class RemoteProfile {
    enum Route {
        SONY, REMOTE_MIX;

        // Do not broaden Sony's existing predicate, even if a new profile needs a different route.
        boolean accepts(boolean source, boolean remoteMix, String address) {
            if (!source || !remoteMix || address == null) return false;
            switch (this) {
                case SONY: return address.contains("mixr:");
                case REMOTE_MIX: return address.startsWith("mixr:") && address.length() > 5;
                default: return false;
            }
        }
    }

    static final RemoteProfile SONY = new RemoteProfile("builtin-sony-vrc-001", "", "", "", 0,
            "SONY TV VRC 001", 0x054c, 0x0eae, RemoteKeyGate.SONY_MIC_SCAN, 0, Route.SONY);

    final String id;
    final Route route;
    private final String digest, manufacturer, model, name;
    private final int sdk, vendor, product, scan, key;

    RemoteProfile(String id, String digest, String manufacturer, String model, int sdk,
                  String name, int vendor, int product, int scan, int key, Route route) {
        this.id = id;
        this.digest = digest;
        this.manufacturer = manufacturer;
        this.model = model;
        this.sdk = sdk;
        this.name = name;
        this.vendor = vendor;
        this.product = product;
        this.scan = scan;
        this.key = key;
        this.route = route;
    }

    static boolean voiceCode(int key) {
        return key == 84 || key == 219 || key == 231; // SEARCH, ASSIST, VOICE_ASSIST
    }

    boolean voice(int scan, int key) {
        return this.scan == scan && (this == SONY || (voiceCode(key) && this.key == key));
    }

    static boolean possibleVoice(int scan, int key, RemoteProfile trial) {
        if (scan == RemoteKeyGate.SONY_MIC_SCAN) return true;
        if (voiceCode(key)) {
            if (trial != null && trial.voice(scan, key)) return true;
            for (RemoteProfile p : BundledRemotes.ALL) if (p.voice(scan, key)) return true;
        }
        return false;
    }

    static RemoteProfile find(RemoteProfile[] profiles, String manufacturer, String model, int sdk,
                              boolean virtual, String name, int vendor, int product) {
        // 1.0 used this exact tuple on every model, independent of Android key code and firmware.
        if (RemoteKeyGate.sony(virtual, name, vendor, product)) return SONY;
        if (virtual || vendor <= 0 || product <= 0 || name == null ||
                SONY.name.equalsIgnoreCase(name) || (vendor == SONY.vendor && product == SONY.product) ||
                "BRAVIA 4K AE2".equalsIgnoreCase(model)) return null;

        RemoteProfile match = null;
        for (RemoteProfile p : profiles) {
            if (p.vendor != vendor || p.product != product || !p.name.equals(name) ||
                    p.sdk != sdk || !p.manufacturer.equals(manufacturer) || !p.model.equals(model)) continue;
            if (match != null || p.route != Route.REMOTE_MIX || p.scan <= 0 || !voiceCode(p.key)) return null;
            match = p;
        }
        return match;
    }

    // A real press on the diagnostic sheet can create a one-session, non-activatable match.
    static RemoteProfile trial(String manufacturer, String model, int sdk, boolean virtual, String name,
                               int vendor, int product, int scan, int code, long heldMs) {
        if (heldMs < 500 || scan <= 0 || !voiceCode(code) || name == null || name.trim().isEmpty() ||
                manufacturer == null || model == null) return null;
        RemoteProfile p = new RemoteProfile("trial", "", manufacturer, model, sdk, name,
                vendor, product, scan, code, Route.REMOTE_MIX);
        return find(new RemoteProfile[]{p}, manufacturer, model, sdk, virtual, name, vendor, product)==p ? p : null;
    }

    boolean trialOnly() { return this != SONY && digest.isEmpty(); }

    // One opt-in per profile and firmware. Local only, never sent to the Mac.
    String activation(String firmware) { return digest + "/" + firmware; }

    boolean allowed(boolean selfCheck, String firmware, String saved) {
        return this == SONY || selfCheck || (!digest.isEmpty() && activation(firmware).equals(saved));
    }
}
