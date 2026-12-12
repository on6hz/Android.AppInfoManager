package com.appinfomanager.data;

import android.app.AppOpsManager;
import android.app.usage.NetworkStats;
import android.app.usage.NetworkStatsManager;
import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.ConnectivityManager;
import android.os.Process;
import android.os.UserHandle;
import android.os.storage.StorageManager;
import android.util.LruCache;

import com.appinfomanager.model.AppEntry;
import com.appinfomanager.model.ColumnDef;
import com.appinfomanager.root.RootClient;

import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public class AppRepository {
    private final Context ctx;
    private final PackageManager pm;
    private final RootClient root;
    private final LruCache<String, Drawable> iconCache = new LruCache<>(240);

    public static class SkeletonResult {
        public final List<AppEntry> apps = new ArrayList<>();
        public final Set<String> launchablePkgs = new HashSet<>();
        public final Set<String> extraSettingsPkgs = new HashSet<>();
        public long loadMs;
    }

    public static class RootPkgData {
        public String packageName;
        public int uid;
        public boolean isSystem;
        public boolean isUpdatedSystem;
        public boolean isEnabled;
        public boolean isHidden;
        public boolean isSuspended;
        public boolean isArchived;
        public boolean notifEnabled;
        public int netPolicy;
        public int batteryMode;
        public boolean manageIfUnused;
        public int advDeclaredMask;
        public int advGrantedMask;
        public long versionCode;
        public long firstInstallTime;
        public long lastUpdateTime;
        public String versionName;
    }

    public static class RootSnapshotResult {
        public boolean rootOk = false;
        public String rootError = "";
        public long cycleStartMs = 0;
        public long cycleEndMs = 0;
        public int cycleDay = 1;
        public final Map<String, RootPkgData> pkgMap = new HashMap<>();
        public final Map<Integer, Double> batMahByUid = new HashMap<>();
        public double totalBatteryMah = 0.0;
        public int activeAdvMask = 0;
        public long loadMs;
    }

    public static class TrafficResult {
        public final Map<Integer, Long> wifiByUid = new HashMap<>();
        public final Map<Integer, Long> mobileByUid = new HashMap<>();
        public long loadMs;
    }

    public static class StorageSize {
        public long total;
        public long app;
        public long data;
        public long cache;
    }

    public static class StorageResult {
        public final Map<String, StorageSize> byPkg = new HashMap<>();
        public long loadMs;
    }

    public AppRepository(Context ctx) {
        this.ctx = ctx.getApplicationContext();
        this.pm = this.ctx.getPackageManager();
        this.root = RootClient.get(this.ctx);
    }

    public RootClient getRoot() {
        return root;
    }

    public Drawable getIcon(String pkg) {
        Drawable d = iconCache.get(pkg);
        if (d != null) return d;
        try {
            d = pm.getApplicationIcon(pkg);
        } catch (Throwable ignored) {
            d = ctx.getDrawable(android.R.drawable.sym_def_app_icon);
        }
        if (d != null) iconCache.put(pkg, d);
        return d;
    }

    /**
     * Stage 1 (Fast, ~100-200ms): Local PackageManager scan so the UI renders immediately.
     */
    public SkeletonResult loadQuickSkeleton() {
        long t0 = System.currentTimeMillis();
        SkeletonResult res = new SkeletonResult();

        try {
            Intent prefIntent = new Intent(Intent.ACTION_APPLICATION_PREFERENCES);
            List<ResolveInfo> ris = pm.queryIntentActivities(prefIntent, PackageManager.MATCH_ALL);
            for (ResolveInfo ri : ris) {
                if (ri.activityInfo != null) res.extraSettingsPkgs.add(ri.activityInfo.packageName);
            }
        } catch (Throwable ignored) {}

        try {
            Intent mainIntent = new Intent(Intent.ACTION_MAIN);
            mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> ris = pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL);
            for (ResolveInfo ri : ris) {
                if (ri.activityInfo != null) res.launchablePkgs.add(ri.activityInfo.packageName);
            }
        } catch (Throwable ignored) {}

        try {
            List<PackageInfo> pkgs = pm.getInstalledPackages(PackageManager.MATCH_DISABLED_COMPONENTS);
            for (PackageInfo pi : pkgs) {
                ApplicationInfo ai = pi.applicationInfo;
                if (ai == null) continue;
                AppEntry e = new AppEntry();
                e.packageName = pi.packageName;
                e.uid = ai.uid;
                e.isSystem = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                e.isUpdatedSystem = (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                e.isEnabled = ai.enabled;
                e.versionName = pi.versionName != null ? pi.versionName : "";
                e.versionCode = pi.getLongVersionCode();
                e.firstInstallTime = pi.firstInstallTime;
                e.lastUpdateTime = pi.lastUpdateTime;
                enrichLocalMetadata(e, ai, res.launchablePkgs, res.extraSettingsPkgs);
                res.apps.add(e);
            }
        } catch (Throwable ignored) {}

        res.loadMs = System.currentTimeMillis() - t0;
        return res;
    }

    /**
     * Stage 2: Persistent Root Bridge snapshot (cycle, toggles, hidden/suspended/archived, battery).
     */
    public RootSnapshotResult loadRootSnapshot() {
        long t0 = System.currentTimeMillis();
        RootSnapshotResult res = new RootSnapshotResult();

        boolean ready = root.ensureStarted();
        res.rootOk = ready;
        if (!ready) {
            res.rootError = root.getLastError();
            res.loadMs = System.currentTimeMillis() - t0;
            return res;
        }

        // Ensure our app has PACKAGE_USAGE_STATS for NetworkStatsManager & StorageStatsManager
        root.grantSelfUsageStats(ctx.getPackageName(), ctx.getApplicationInfo().uid);

        try {
            List<String> lines = root.send("SNAPSHOT");
            for (String line : lines) {
                if (line.startsWith("CYCLE\t")) {
                    String[] p = line.split("\t");
                    if (p.length >= 4) {
                        res.cycleStartMs = Long.parseLong(p[1]);
                        res.cycleEndMs = Long.parseLong(p[2]);
                        res.cycleDay = Integer.parseInt(p[3]);
                    }
                } else if (line.startsWith("BAT\t")) {
                    String[] p = line.split("\t");
                    if (p.length >= 3) {
                        int uid = Integer.parseInt(p[1]);
                        double mah = Double.parseDouble(p[2]);
                        res.batMahByUid.put(uid, mah);
                        res.totalBatteryMah += mah;
                    }
                } else if (line.startsWith("PKG\t")) {
                    String[] p = line.split("\t", -1);
                    if (p.length < 19) continue;
                    RootPkgData d = new RootPkgData();
                    d.packageName = p[1];
                    d.uid = Integer.parseInt(p[2]);
                    d.isSystem = "1".equals(p[3]);
                    d.isUpdatedSystem = "1".equals(p[4]);
                    d.isEnabled = "1".equals(p[5]);
                    d.isHidden = "1".equals(p[6]);
                    d.isSuspended = "1".equals(p[7]);
                    d.isArchived = "1".equals(p[8]);
                    d.notifEnabled = "1".equals(p[9]);
                    d.netPolicy = Integer.parseInt(p[10]);
                    d.batteryMode = Integer.parseInt(p[11]);
                    d.manageIfUnused = "1".equals(p[12]);
                    d.advDeclaredMask = Integer.parseInt(p[13]);
                    d.advGrantedMask = Integer.parseInt(p[14]);
                    d.versionCode = Long.parseLong(p[15]);
                    d.firstInstallTime = Long.parseLong(p[16]);
                    d.lastUpdateTime = Long.parseLong(p[17]);
                    d.versionName = p[18];
                    res.activeAdvMask |= d.advDeclaredMask;
                    res.pkgMap.put(d.packageName, d);
                }
            }
        } catch (Throwable t) {
            res.rootOk = false;
            res.rootError = t.getMessage() != null ? t.getMessage() : t.toString();
        }
        res.loadMs = System.currentTimeMillis() - t0;
        return res;
    }

    public AppEntry createEntryFromRoot(RootPkgData d, Set<String> launchablePkgs, Set<String> extraSettingsPkgs) {
        AppEntry e = new AppEntry();
        e.packageName = d.packageName;
        applyRootData(e, d);
        ApplicationInfo ai = null;
        try {
            ai = pm.getApplicationInfo(e.packageName, PackageManager.MATCH_UNINSTALLED_PACKAGES);
        } catch (Throwable ignored) {}
        enrichLocalMetadata(e, ai, launchablePkgs, extraSettingsPkgs);
        return e;
    }

    public static void applyRootData(AppEntry e, RootPkgData d) {
        e.uid = d.uid;
        e.isSystem = d.isSystem;
        e.isUpdatedSystem = d.isUpdatedSystem;
        e.isEnabled = d.isEnabled;
        e.isHidden = d.isHidden;
        e.isSuspended = d.isSuspended;
        e.isArchived = d.isArchived;
        e.notifEnabled = d.notifEnabled;
        e.netPolicy = d.netPolicy;
        e.batteryMode = d.batteryMode;
        e.manageIfUnused = d.manageIfUnused;
        e.advDeclaredMask = d.advDeclaredMask;
        e.advGrantedMask = d.advGrantedMask;
        e.versionCode = d.versionCode;
        e.firstInstallTime = d.firstInstallTime;
        e.lastUpdateTime = d.lastUpdateTime;
        if (d.versionName != null) e.versionName = d.versionName;
        e.rootDataLoaded = true;
    }

    public static class SingleRefreshResult {
        public boolean ok = false;
        public boolean removed = false;
        public boolean changed = false;
        public RootPkgData rootData;
        public StorageSize storage;
        public long elapsedMs;
    }

    /**
     * Ultra-fast (~10-20ms) targeted refresh of a single app after returning from a Settings/Store jump.
     */
    public SingleRefreshResult refreshSingleApp(String pkg) {
        long t0 = System.currentTimeMillis();
        SingleRefreshResult res = new SingleRefreshResult();
        try {
            if (root.ensureStarted()) {
                List<String> lines = root.send("GET_ONE", pkg);
                for (String line : lines) {
                    if (line.startsWith("GONE\t")) {
                        res.ok = true;
                        res.removed = true;
                        res.elapsedMs = System.currentTimeMillis() - t0;
                        return res;
                    } else if (line.startsWith("PKG\t")) {
                        String[] p = line.split("\t", -1);
                        if (p.length >= 19) {
                            RootPkgData d = new RootPkgData();
                            d.packageName = p[1];
                            d.uid = Integer.parseInt(p[2]);
                            d.isSystem = "1".equals(p[3]);
                            d.isUpdatedSystem = "1".equals(p[4]);
                            d.isEnabled = "1".equals(p[5]);
                            d.isHidden = "1".equals(p[6]);
                            d.isSuspended = "1".equals(p[7]);
                            d.isArchived = "1".equals(p[8]);
                            d.notifEnabled = "1".equals(p[9]);
                            d.netPolicy = Integer.parseInt(p[10]);
                            d.batteryMode = Integer.parseInt(p[11]);
                            d.manageIfUnused = "1".equals(p[12]);
                            d.advDeclaredMask = Integer.parseInt(p[13]);
                            d.advGrantedMask = Integer.parseInt(p[14]);
                            d.versionCode = Long.parseLong(p[15]);
                            d.firstInstallTime = Long.parseLong(p[16]);
                            d.lastUpdateTime = Long.parseLong(p[17]);
                            d.versionName = p[18];
                            res.rootData = d;
                            res.ok = true;
                        }
                    }
                }
            }
            // Refresh single-package storage sizes (~1ms)
            try {
                StorageStatsManager ssm = (StorageStatsManager) ctx.getSystemService(Context.STORAGE_STATS_SERVICE);
                if (ssm != null) {
                    StorageStats st = ssm.queryStatsForPackage(StorageManager.UUID_DEFAULT, pkg, Process.myUserHandle());
                    if (st != null) {
                        StorageSize sz = new StorageSize();
                        sz.app = Math.max(0L, st.getAppBytes());
                        sz.cache = Math.max(0L, st.getCacheBytes());
                        long rawData = Math.max(0L, st.getDataBytes());
                        sz.data = Math.max(0L, rawData - sz.cache);
                        sz.total = sz.app + rawData;
                        res.storage = sz;
                    }
                }
            } catch (Throwable ignored) {}
        } catch (Throwable ignored) {}
        res.elapsedMs = System.currentTimeMillis() - t0;
        return res;
    }

    /**
     * Stage 3A: Wi-Fi and Mobile data usage from exact billing cycle start (or custom window).
     */
    @SuppressWarnings("deprecation")
    public TrafficResult loadTrafficStats(long startMs, long endMs) {
        long t0 = System.currentTimeMillis();
        TrafficResult res = new TrafficResult();
        try {
            NetworkStatsManager nsm = (NetworkStatsManager) ctx.getSystemService(Context.NETWORK_STATS_SERVICE);
            if (nsm == null) return res;
            NetworkStats.Bucket bucket = new NetworkStats.Bucket();

            try (NetworkStats ns = nsm.querySummary(ConnectivityManager.TYPE_WIFI, null, startMs, endMs)) {
                while (ns.hasNextBucket()) {
                    ns.getNextBucket(bucket);
                    int uid = bucket.getUid();
                    long bytes = bucket.getRxBytes() + bucket.getTxBytes();
                    if (bytes > 0) {
                        Long cur = res.wifiByUid.get(uid);
                        res.wifiByUid.put(uid, (cur != null ? cur : 0L) + bytes);
                    }
                }
            } catch (Throwable ignored) {}

            try (NetworkStats ns = nsm.querySummary(ConnectivityManager.TYPE_MOBILE, null, startMs, endMs)) {
                while (ns.hasNextBucket()) {
                    ns.getNextBucket(bucket);
                    int uid = bucket.getUid();
                    long bytes = bucket.getRxBytes() + bucket.getTxBytes();
                    if (bytes > 0) {
                        Long cur = res.mobileByUid.get(uid);
                        res.mobileByUid.put(uid, (cur != null ? cur : 0L) + bytes);
                    }
                }
            } catch (Throwable ignored) {}
        } catch (Throwable ignored) {}
        res.loadMs = System.currentTimeMillis() - t0;
        return res;
    }

    /**
     * Stage 3B: Per-package storage breakdown (App / User Data / Cache / Total), matching App Info.
     */
    public StorageResult loadStorageSizes(List<String> packageNames) {
        long t0 = System.currentTimeMillis();
        StorageResult res = new StorageResult();
        try {
            StorageStatsManager ssm = (StorageStatsManager) ctx.getSystemService(Context.STORAGE_STATS_SERVICE);
            if (ssm == null) return res;
            UUID uuid = StorageManager.UUID_DEFAULT;
            UserHandle user = Process.myUserHandle();
            for (String pkg : packageNames) {
                try {
                    StorageStats st = ssm.queryStatsForPackage(uuid, pkg, user);
                    if (st != null) {
                        StorageSize sz = new StorageSize();
                        sz.app = Math.max(0L, st.getAppBytes());
                        sz.cache = Math.max(0L, st.getCacheBytes());
                        long rawData = Math.max(0L, st.getDataBytes());
                        // In Android StorageStats, dataBytes includes cacheBytes
                        sz.data = Math.max(0L, rawData - sz.cache);
                        sz.total = sz.app + rawData;
                        res.byPkg.put(pkg, sz);
                    }
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
        res.loadMs = System.currentTimeMillis() - t0;
        return res;
    }

    public static long fallbackMonthCycleStartMs() {
        return LocalDate.now()
            .withDayOfMonth(1)
            .atStartOfDay(ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli();
    }

    private void enrichLocalMetadata(AppEntry e, ApplicationInfo ai,
                                     Set<String> launchablePkgs, Set<String> extraSettingsPkgs) {
        e.hasLaunchIntent = launchablePkgs.contains(e.packageName);
        e.hasAdditionalSettings = extraSettingsPkgs.contains(e.packageName);

        if (ai != null) {
            try {
                CharSequence lbl = ai.loadLabel(pm);
                e.label = (lbl != null && lbl.length() > 0) ? lbl.toString().trim() : e.packageName;
            } catch (Throwable ignored) {
                e.label = e.packageName;
            }
        } else {
            e.label = e.packageName;
        }

        try {
            InstallSourceInfo isi = pm.getInstallSourceInfo(e.packageName);
            String inst = isi.getInstallingPackageName();
            if (inst == null || inst.isEmpty()) inst = isi.getInitiatingPackageName();
            e.installerPackage = inst != null ? inst : "";
        } catch (Throwable ignored) {
            e.installerPackage = "";
        }
        e.installerLabel = resolveInstallerLabel(e.installerPackage, e.isSystem);
    }

    private String resolveInstallerLabel(String pkg, boolean isSystem) {
        if (pkg == null || pkg.isEmpty()) {
            return isSystem ? "System" : "ADB / Direct";
        }
        switch (pkg) {
            case "com.android.vending": return "Play Store";
            case "org.fdroid.fdroid":
            case "org.fdroid.basic": return "F-Droid";
            case "com.looker.droidify": return "Droid-ify";
            case "com.aurora.store": return "Aurora Store";
            case "com.google.android.packageinstaller":
            case "com.android.packageinstaller": return "Package Installer";
            case "com.android.shell": return "ADB";
            case "dev.imranr.obtainium":
            case "dev.imranr.obtainium.fdroid": return "Obtainium";
            default:
                try {
                    ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                    CharSequence l = ai.loadLabel(pm);
                    if (l != null && l.length() > 0) return l.toString();
                } catch (Throwable ignored) {}
                return pkg;
        }
    }

    public void applyColumnChange(AppEntry e, ColumnDef col, Integer targetVal) throws IOException {
        switch (col) {
            case NOTIF: {
                boolean next = targetVal != null ? (targetVal != 0) : !e.notifEnabled;
                root.setNotif(e.packageName, e.uid, next);
                e.notifEnabled = next;
                break;
            }
            case NET_ALL:
                applyNetFlag(e, AppEntry.POLICY_REJECT_ALL, targetVal);
                break;
            case NET_WIFI:
                applyNetFlag(e, AppEntry.POLICY_REJECT_WIFI, targetVal);
                break;
            case NET_CELL:
                applyNetFlag(e, AppEntry.POLICY_REJECT_CELLULAR, targetVal);
                break;
            case NET_VPN:
                applyNetFlag(e, AppEntry.POLICY_REJECT_VPN, targetVal);
                break;
            case NET_BG: {
                boolean allowBg = targetVal != null ? (targetVal != 0) : !e.isNetBgAllowed();
                int nextPol = e.netPolicy;
                if (allowBg) {
                    nextPol &= ~AppEntry.POLICY_REJECT_METERED_BACKGROUND;
                } else {
                    nextPol = (nextPol & ~AppEntry.POLICY_ALLOW_METERED_BACKGROUND)
                        | AppEntry.POLICY_REJECT_METERED_BACKGROUND;
                }
                root.setNetPolicy(e.uid, nextPol);
                e.netPolicy = nextPol;
                break;
            }
            case NET_UNR: {
                boolean allowUnr = targetVal != null ? (targetVal != 0) : !e.isNetUnrestricted();
                int nextPol = e.netPolicy;
                if (allowUnr) {
                    nextPol = (nextPol & ~AppEntry.POLICY_REJECT_METERED_BACKGROUND)
                        | AppEntry.POLICY_ALLOW_METERED_BACKGROUND;
                } else {
                    nextPol &= ~AppEntry.POLICY_ALLOW_METERED_BACKGROUND;
                }
                root.setNetPolicy(e.uid, nextPol);
                e.netPolicy = nextPol;
                break;
            }
            case BAT_MODE: {
                int next = targetVal != null ? targetVal : ((e.batteryMode + 1) % 3);
                root.setBgMode(e.packageName, e.uid, next);
                e.batteryMode = next;
                break;
            }
            case UNUSED: {
                boolean next = targetVal != null ? (targetVal != 0) : !e.manageIfUnused;
                root.setManageUnused(e.packageName, e.uid, next);
                e.manageIfUnused = next;
                break;
            }
            default:
                if (col.kind == ColumnDef.Kind.ADV) {
                    if (!e.isAdvDeclared(col.advIndex)) return;
                    boolean cur = e.isAdvGranted(col.advIndex);
                    boolean next = targetVal != null ? (targetVal != 0) : !cur;
                    int op = AppEntry.ADV_OP_CODES[col.advIndex];
                    int mode = next ? AppOpsManager.MODE_ALLOWED : AppOpsManager.MODE_IGNORED;
                    root.setAppOp(op, e.uid, e.packageName, mode);
                    if (next) e.advGrantedMask |= (1 << col.advIndex);
                    else e.advGrantedMask &= ~(1 << col.advIndex);
                }
                break;
        }
    }

    private void applyNetFlag(AppEntry e, int rejectBit, Integer targetVal) throws IOException {
        boolean curAllowed = (e.netPolicy & rejectBit) == 0;
        boolean nextAllowed = targetVal != null ? (targetVal != 0) : !curAllowed;
        int nextPol = nextAllowed ? (e.netPolicy & ~rejectBit) : (e.netPolicy | rejectBit);
        root.setNetPolicy(e.uid, nextPol);
        e.netPolicy = nextPol;
    }

    // --- Single & Batch Functions ---

    public void forceStop(AppEntry e) throws IOException {
        root.shell("am force-stop " + safePkg(e.packageName));
    }

    public void clearCache(AppEntry e) throws IOException {
        root.clearCache(e.packageName);
        e.sizeTotalBytes = Math.max(0L, e.sizeTotalBytes - e.sizeCacheBytes);
        e.sizeCacheBytes = 0L;
    }

    public void clearData(AppEntry e) throws IOException {
        root.shell("pm clear --user 0 " + safePkg(e.packageName));
        e.sizeDataBytes = 0L;
        e.sizeCacheBytes = 0L;
        e.sizeTotalBytes = e.sizeAppBytes;
    }

    public void setEnabled(AppEntry e, boolean enable) throws IOException {
        if (enable) {
            root.shell("pm enable --user 0 " + safePkg(e.packageName));
            e.isEnabled = true;
        } else {
            root.shell("pm disable-user --user 0 " + safePkg(e.packageName));
            e.isEnabled = false;
        }
    }

    public void setSuspended(AppEntry e, boolean suspend) throws IOException {
        if (suspend) {
            root.shell("pm suspend --user 0 " + safePkg(e.packageName));
            e.isSuspended = true;
        } else {
            root.shell("pm unsuspend --user 0 " + safePkg(e.packageName));
            e.isSuspended = false;
        }
    }

    public void setHidden(AppEntry e, boolean hidden) throws IOException {
        root.setHidden(e.packageName, hidden);
        e.isHidden = hidden;
    }

    public void archive(AppEntry e) throws IOException {
        root.shell("pm archive --user 0 " + safePkg(e.packageName));
        e.isArchived = true;
    }

    public void uninstall(AppEntry e) throws IOException {
        if (e.isSystem) {
            root.shell("pm uninstall --user 0 " + safePkg(e.packageName));
        } else {
            root.shell("pm uninstall " + safePkg(e.packageName));
        }
    }

    private static String safePkg(String pkg) {
        if (pkg == null || !pkg.matches("[a-zA-Z0-9._]+")) {
            throw new IllegalArgumentException("Bad pkg: " + pkg);
        }
        return pkg;
    }

    public static String formatBytesShort(long bytes) {
        if (bytes <= 0) return "·";
        if (bytes < 1024L) return bytes + "B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return String.format(Locale.US, "%.0fK", kb);
        double mb = kb / 1024.0;
        if (mb < 100.0) return String.format(Locale.US, "%.1fM", mb);
        if (mb < 1024.0) return String.format(Locale.US, "%.0fM", mb);
        double gb = mb / 1024.0;
        if (gb < 10.0) return String.format(Locale.US, "%.2fG", gb);
        return String.format(Locale.US, "%.1fG", gb);
    }

    public static String formatBatteryShort(float pct, double mah) {
        if (mah < 0.1) return "·";
        if (pct >= 10f) return String.format(Locale.US, "%.0f%%", pct);
        if (pct >= 0.5f) return String.format(Locale.US, "%.1f%%", pct);
        return "<1%";
    }
}
