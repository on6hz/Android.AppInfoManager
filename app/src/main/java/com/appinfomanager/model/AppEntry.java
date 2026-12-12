package com.appinfomanager.model;

public class AppEntry {
    // LineageOS 22 / Android 15 NetworkPolicyManager bitflags (verified on device)
    public static final int POLICY_REJECT_METERED_BACKGROUND = 1;
    public static final int POLICY_ALLOW_METERED_BACKGROUND  = 4;
    public static final int POLICY_REJECT_WIFI               = 32768;  // 1 << 15
    public static final int POLICY_REJECT_CELLULAR           = 65536;  // 1 << 16
    public static final int POLICY_REJECT_VPN                = 131072; // 1 << 17
    public static final int POLICY_REJECT_ALL                = 262144; // 1 << 18

    // Background battery 3-state
    public static final int BG_RESTRICTED   = 0;
    public static final int BG_OPTIMIZED    = 1;
    public static final int BG_UNRESTRICTED = 2;

    // Advanced special permission bit indices
    public static final int ADV_OVR = 0; // SYSTEM_ALERT_WINDOW (op 24)
    public static final int ADV_SYS = 1; // WRITE_SETTINGS (op 23)
    public static final int ADV_APK = 2; // REQUEST_INSTALL_PACKAGES (op 66)
    public static final int ADV_PIP = 3; // PICTURE_IN_PICTURE (op 67)
    public static final int ADV_ALM = 4; // SCHEDULE_EXACT_ALARM (op 107)
    public static final int ADV_FIL = 5; // MANAGE_EXTERNAL_STORAGE (op 92)
    public static final int ADV_USG = 6; // GET_USAGE_STATS (op 43)
    public static final int ADV_FSI = 7; // USE_FULL_SCREEN_INTENT (op 133)
    public static final int ADV_COUNT = 8;

    public static final int[] ADV_OP_CODES = {
        24,  // SYSTEM_ALERT_WINDOW
        23,  // WRITE_SETTINGS
        66,  // REQUEST_INSTALL_PACKAGES
        67,  // PICTURE_IN_PICTURE
        107, // SCHEDULE_EXACT_ALARM
        92,  // MANAGE_EXTERNAL_STORAGE
        43,  // GET_USAGE_STATS
        133  // USE_FULL_SCREEN_INTENT
    };

    // Identity
    public String packageName;
    public String label;
    public int uid;
    public String versionName = "";
    public long versionCode;
    public String installerPackage = "";
    public String installerLabel = "Unknown";
    public long firstInstallTime;
    public long lastUpdateTime;

    // Classification & freeze state
    public boolean isSystem;
    public boolean isUpdatedSystem;
    public boolean isEnabled = true;
    public boolean isSuspended;
    public boolean isHidden;
    public boolean isArchived;
    public boolean hasLaunchIntent;
    public boolean hasAdditionalSettings;

    // Progressive loading flags (decoupled stages)
    public boolean rootDataLoaded = false;
    public boolean trafficLoaded = false;
    public boolean storageLoaded = false;

    // Live toggles (Stage 2: Root Bridge)
    public boolean notifEnabled = true;
    public int netPolicy = 0;
    public int batteryMode = BG_OPTIMIZED;
    public boolean manageIfUnused = true;
    public int advDeclaredMask = 0;
    public int advGrantedMask = 0;

    // Traffic & Battery stats
    public long wifiBytes = 0;
    public long mobileBytes = 0;
    public double batteryMah = 0.0;
    public float batteryPct = 0f;

    // Storage sizes (Stage 3: StorageStatsManager, exact AOSP Settings breakdown)
    public long sizeTotalBytes = 0;
    public long sizeAppBytes = 0;
    public long sizeDataBytes = 0;
    public long sizeCacheBytes = 0;

    // UI transient state
    public boolean selected = false;

    public boolean isNetAllAllowed()     { return (netPolicy & POLICY_REJECT_ALL) == 0; }
    public boolean isNetWifiAllowed()    { return (netPolicy & POLICY_REJECT_WIFI) == 0; }
    public boolean isNetCellAllowed()    { return (netPolicy & POLICY_REJECT_CELLULAR) == 0; }
    public boolean isNetVpnAllowed()     { return (netPolicy & POLICY_REJECT_VPN) == 0; }
    public boolean isNetBgAllowed()      { return (netPolicy & POLICY_REJECT_METERED_BACKGROUND) == 0; }
    public boolean isNetUnrestricted()   { return (netPolicy & POLICY_ALLOW_METERED_BACKGROUND) != 0; }

    public boolean isAdvDeclared(int idx) { return (advDeclaredMask & (1 << idx)) != 0; }
    public boolean isAdvGranted(int idx)  { return (advGrantedMask & (1 << idx)) != 0; }

    public int getStatusRank() {
        int r = 0;
        if (isHidden) r += 8;
        if (isSuspended) r += 4;
        if (!isEnabled) r += 2;
        if (isArchived) r += 1;
        return r;
    }

    public String getStatusTags() {
        StringBuilder sb = new StringBuilder();
        if (!isEnabled) sb.append("[D]");
        if (isSuspended) sb.append("[S]");
        if (isHidden) sb.append("[H]");
        if (isArchived) sb.append("[A]");
        return sb.toString();
    }

    public boolean hasStoreJump() {
        return "com.android.vending".equals(installerPackage)
            || "org.fdroid.fdroid".equals(installerPackage)
            || "com.looker.droidify".equals(installerPackage)
            || "com.aurora.store".equals(installerPackage)
            || "org.fdroid.basic".equals(installerPackage);
    }
}
