package com.appinfomanager.root;

import android.app.AppOpsManager;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.os.IBinder;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Persistent UID-0 helper launched via:
 *   su -c "CLASSPATH=<apkPath> app_process64 /system/bin com.appinfomanager.root.RootBridgeMain"
 * Communicates over stdin/stdout with simple line-framed commands.
 */
public class RootBridgeMain {
    private static final int OP_RUN_ANY_IN_BACKGROUND = 70;
    private static final int OP_AUTO_REVOKE = 97;
    private static final int OP_GET_USAGE_STATS = 43;

    private static final int[] ADV_OPS = { 24, 23, 66, 67, 107, 92, 43, 133 };
    private static final String[] ADV_PERMS = {
        "android.permission.SYSTEM_ALERT_WINDOW",
        "android.permission.WRITE_SETTINGS",
        "android.permission.REQUEST_INSTALL_PACKAGES",
        null, // PiP checked via activity flags or appop
        "android.permission.SCHEDULE_EXACT_ALARM",
        "android.permission.MANAGE_EXTERNAL_STORAGE",
        "android.permission.PACKAGE_USAGE_STATS",
        "android.permission.USE_FULL_SCREEN_INTENT"
    };

    private static final long MATCH_UNINSTALLED_PACKAGES = 0x00002000L;
    private static final long MATCH_DISABLED_COMPONENTS  = 0x00000200L;
    private static final long MATCH_ARCHIVED_PACKAGES    = 1L << 32;
    private static final long GET_PERMISSIONS            = 0x00001000L;
    private static final long GET_ACTIVITIES             = 0x00000001L;
    private static final int  FLAG_SUPPORTS_PIP          = 0x00400000;

    private Object pmSvc;
    private Object notifSvc;
    private Object netPolicySvc;
    private Object appOpsSvc;
    private Object deviceIdleSvc;
    private Object hibernationSvc;
    private Object batteryStatsSvc;

    private Method pmGetInstalledPackages;
    private Method pmGetPackageInfo;
    private Method pmGetHidden;
    private Method pmSetHidden;
    private Method pmIsSuspended;
    private Method pmDeleteCache;
    private Method notifAreEnabled;
    private Method notifSetEnabled;
    private Method netGetUidPolicy;
    private Method netSetUidPolicy;
    private Method netGetNetworkPolicies;
    private Method appOpsCheckOp;
    private Method appOpsSetMode;
    private Method appOpsSetUidMode;
    private Method idleGetFullWhitelist;
    private Method idleIsWhitelistApp;
    private Method idleAddWhitelist;
    private Method idleRemoveWhitelist;
    private Method hibSetHibernating;
    private Method batGetUsageStats;

    public static void main(String[] args) {
        try {
            new RootBridgeMain().run();
        } catch (Throwable t) {
            System.err.println("FATAL: " + t);
            t.printStackTrace(System.err);
            System.exit(1);
        }
    }

    private void initServices() throws Exception {
        Class<?> sm = Class.forName("android.os.ServiceManager");
        Method getService = sm.getMethod("getService", String.class);

        pmSvc = asInterface("android.content.pm.IPackageManager$Stub", (IBinder) getService.invoke(null, "package"));
        notifSvc = asInterface("android.app.INotificationManager$Stub", (IBinder) getService.invoke(null, "notification"));
        netPolicySvc = asInterface("android.net.INetworkPolicyManager$Stub", (IBinder) getService.invoke(null, "netpolicy"));
        appOpsSvc = asInterface("com.android.internal.app.IAppOpsService$Stub", (IBinder) getService.invoke(null, "appops"));
        deviceIdleSvc = asInterface("android.os.IDeviceIdleController$Stub", (IBinder) getService.invoke(null, "deviceidle"));
        try {
            hibernationSvc = asInterface("android.apphibernation.IAppHibernationService$Stub", (IBinder) getService.invoke(null, "app_hibernation"));
        } catch (Throwable ignored) {}
        try {
            batteryStatsSvc = asInterface("com.android.internal.app.IBatteryStats$Stub", (IBinder) getService.invoke(null, "batterystats"));
        } catch (Throwable ignored) {}

        pmGetInstalledPackages = pmSvc.getClass().getMethod("getInstalledPackages", long.class, int.class);
        pmGetPackageInfo = pmSvc.getClass().getMethod("getPackageInfo", String.class, long.class, int.class);
        pmGetHidden = pmSvc.getClass().getMethod("getApplicationHiddenSettingAsUser", String.class, int.class);
        pmSetHidden = pmSvc.getClass().getMethod("setApplicationHiddenSettingAsUser", String.class, boolean.class, int.class);
        pmIsSuspended = pmSvc.getClass().getMethod("isPackageSuspendedForUser", String.class, int.class);
        for (Method m : pmSvc.getClass().getMethods()) {
            if (m.getName().equals("deleteApplicationCacheFilesAsUser") && m.getParameterCount() == 3) {
                pmDeleteCache = m;
                break;
            }
        }

        notifAreEnabled = notifSvc.getClass().getMethod("areNotificationsEnabledForPackage", String.class, int.class);
        notifSetEnabled = notifSvc.getClass().getMethod("setNotificationsEnabledForPackage", String.class, int.class, boolean.class);

        netGetUidPolicy = netPolicySvc.getClass().getMethod("getUidPolicy", int.class);
        netSetUidPolicy = netPolicySvc.getClass().getMethod("setUidPolicy", int.class, int.class);
        try {
            netGetNetworkPolicies = netPolicySvc.getClass().getMethod("getNetworkPolicies", String.class);
        } catch (Throwable ignored) {}

        appOpsCheckOp = appOpsSvc.getClass().getMethod("checkOperation", int.class, int.class, String.class);
        appOpsSetMode = appOpsSvc.getClass().getMethod("setMode", int.class, int.class, String.class, int.class);
        appOpsSetUidMode = appOpsSvc.getClass().getMethod("setUidMode", int.class, int.class, int.class);

        idleGetFullWhitelist = deviceIdleSvc.getClass().getMethod("getFullPowerWhitelist");
        idleIsWhitelistApp = deviceIdleSvc.getClass().getMethod("isPowerSaveWhitelistApp", String.class);
        idleAddWhitelist = deviceIdleSvc.getClass().getMethod("addPowerSaveWhitelistApp", String.class);
        idleRemoveWhitelist = deviceIdleSvc.getClass().getMethod("removePowerSaveWhitelistApp", String.class);

        if (hibernationSvc != null) {
            hibSetHibernating = hibernationSvc.getClass().getMethod("setHibernatingForUser", String.class, int.class, boolean.class);
        }
        if (batteryStatsSvc != null) {
            batGetUsageStats = batteryStatsSvc.getClass().getMethod("getBatteryUsageStats", List.class);
        }
    }

    private static Object asInterface(String stubClass, IBinder binder) throws Exception {
        if (binder == null) return null;
        Class<?> stub = Class.forName(stubClass);
        return stub.getMethod("asInterface", IBinder.class).invoke(null, binder);
    }

    private void run() throws Exception {
        initServices();
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, "UTF-8"));
        PrintStream out = System.out;
        out.println("READY");
        out.flush();

        String line;
        while ((line = in.readLine()) != null) {
            line = line.trim();
            if (line.isEmpty()) continue;
            String[] parts = line.split("\t", -1);
            if (parts.length < 2) continue;
            String id = parts[0];
            String cmd = parts[1];
            out.println("BEGIN " + id);
            try {
                handleCommand(cmd, parts, out);
                out.println("END " + id + " OK");
            } catch (Throwable t) {
                String msg = t.getCause() != null ? t.getCause().toString() : t.toString();
                out.println("ERR " + msg.replace('\n', ' '));
                out.println("END " + id + " ERR");
            }
            out.flush();
        }
    }

    private void handleCommand(String cmd, String[] p, PrintStream out) throws Exception {
        switch (cmd) {
            case "PING":
                out.println("PONG");
                break;

            case "GRANT_SELF": {
                String pkg = p[2];
                int uid = Integer.parseInt(p[3]);
                setOpSmart(OP_GET_USAGE_STATS, uid, pkg, AppOpsManager.MODE_ALLOWED);
                break;
            }

            case "SNAPSHOT":
                dumpSnapshot(out);
                break;

            case "GET_ONE": {
                dumpOne(p[2], out);
                break;
            }

            case "SET_NOTIF": {
                String pkg = p[2];
                int uid = Integer.parseInt(p[3]);
                boolean enable = "1".equals(p[4]);
                notifSetEnabled.invoke(notifSvc, pkg, uid, enable);
                break;
            }

            case "SET_NET": {
                int uid = Integer.parseInt(p[2]);
                int policy = Integer.parseInt(p[3]);
                netSetUidPolicy.invoke(netPolicySvc, uid, policy);
                break;
            }

            case "SET_BG": {
                String pkg = p[2];
                int uid = Integer.parseInt(p[3]);
                int mode = Integer.parseInt(p[4]); // 0=restricted, 1=optimized, 2=unrestricted
                if (mode == 2) {
                    idleAddWhitelist.invoke(deviceIdleSvc, pkg);
                    setOpSmart(OP_RUN_ANY_IN_BACKGROUND, uid, pkg, AppOpsManager.MODE_ALLOWED);
                } else if (mode == 0) {
                    try { idleRemoveWhitelist.invoke(deviceIdleSvc, pkg); } catch (Throwable ignored) {}
                    setOpSmart(OP_RUN_ANY_IN_BACKGROUND, uid, pkg, AppOpsManager.MODE_IGNORED);
                } else {
                    try { idleRemoveWhitelist.invoke(deviceIdleSvc, pkg); } catch (Throwable ignored) {}
                    setOpSmart(OP_RUN_ANY_IN_BACKGROUND, uid, pkg, AppOpsManager.MODE_ALLOWED);
                }
                break;
            }

            case "SET_UNUSED": {
                String pkg = p[2];
                int uid = Integer.parseInt(p[3]);
                boolean manage = "1".equals(p[4]);
                int opMode = manage ? AppOpsManager.MODE_ALLOWED : AppOpsManager.MODE_IGNORED;
                setOpSmart(OP_AUTO_REVOKE, uid, pkg, opMode);
                if (!manage && hibSetHibernating != null) {
                    try { hibSetHibernating.invoke(hibernationSvc, pkg, 0, false); } catch (Throwable ignored) {}
                }
                break;
            }

            case "SET_APPOP": {
                int op = Integer.parseInt(p[2]);
                int uid = Integer.parseInt(p[3]);
                String pkg = p[4];
                int mode = Integer.parseInt(p[5]);
                setOpSmart(op, uid, pkg, mode);
                break;
            }

            case "SET_HIDDEN": {
                String pkg = p[2];
                boolean hidden = "1".equals(p[3]);
                pmSetHidden.invoke(pmSvc, pkg, hidden, 0);
                break;
            }

            case "CLEAR_CACHE": {
                String pkg = p[2];
                if (pmDeleteCache != null) {
                    try { pmDeleteCache.invoke(pmSvc, pkg, 0, null); } catch (Throwable ignored) {}
                }
                execShell("rm -rf /data/user/0/" + sanitizePkg(pkg) + "/cache/* /data/user/0/" + sanitizePkg(pkg) + "/code_cache/* /sdcard/Android/data/" + sanitizePkg(pkg) + "/cache/*");
                break;
            }

            case "SHELL": {
                String shellCmd = p[2];
                String res = execShell(shellCmd);
                if (!res.isEmpty()) {
                    for (String l : res.split("\n")) {
                        out.println("OUT " + l);
                    }
                }
                break;
            }

            default:
                throw new IllegalArgumentException("Unknown command: " + cmd);
        }
    }

    private void setOpSmart(int op, int uid, String pkg, int targetMode) throws Exception {
        appOpsSetMode.invoke(appOpsSvc, op, uid, pkg, targetMode);
        int actual = (Integer) appOpsCheckOp.invoke(appOpsSvc, op, uid, pkg);
        if (actual != targetMode) {
            appOpsSetUidMode.invoke(appOpsSvc, op, uid, targetMode);
        }
    }

    @SuppressWarnings("unchecked")
    private void dumpSnapshot(PrintStream out) throws Exception {
        // 0. Data billing cycle start/end from system NetworkPolicy (matches Settings -> Data usage)
        if (netGetNetworkPolicies != null) {
            try {
                Object[] pols = (Object[]) netGetNetworkPolicies.invoke(netPolicySvc, "android");
                if (pols != null) {
                    for (Object p : pols) {
                        java.util.Iterator<?> it = (java.util.Iterator<?>) p.getClass().getMethod("cycleIterator").invoke(p);
                        if (it != null && it.hasNext()) {
                            Object range = it.next();
                            java.time.ZonedDateTime lo = (java.time.ZonedDateTime) range.getClass().getMethod("getLower").invoke(range);
                            java.time.ZonedDateTime hi = (java.time.ZonedDateTime) range.getClass().getMethod("getUpper").invoke(range);
                            if (lo != null && hi != null) {
                                out.printf(Locale.US, "CYCLE\t%d\t%d\t%d\n",
                                    lo.toInstant().toEpochMilli(),
                                    hi.toInstant().toEpochMilli(),
                                    lo.getDayOfMonth());
                                break;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {}
        }

        // 1. Doze power-save whitelist
        Set<String> whitelist = new HashSet<>();
        try {
            String[] wl = (String[]) idleGetFullWhitelist.invoke(deviceIdleSvc);
            if (wl != null) Collections.addAll(whitelist, wl);
        } catch (Throwable ignored) {}

        // 2. Installed + disabled + hidden + archived packages
        long flags = MATCH_UNINSTALLED_PACKAGES | MATCH_DISABLED_COMPONENTS | MATCH_ARCHIVED_PACKAGES | GET_PERMISSIONS | GET_ACTIVITIES;
        Object slice = pmGetInstalledPackages.invoke(pmSvc, flags, 0);
        List<PackageInfo> pkgs = (List<PackageInfo>) slice.getClass().getMethod("getList").invoke(slice);

        // Cache net policy per UID (multiple packages may share UID)
        Map<Integer, Integer> uidNetPolicy = new HashMap<>();

        for (PackageInfo pi : pkgs) {
            dumpSinglePackage(pi, whitelist, uidNetPolicy, out);
        }

        // 3. Battery usage per UID since last full charge
        if (batteryStatsSvc != null && batGetUsageStats != null) {
            try {
                Class<?> qbCls = Class.forName("android.os.BatteryUsageStatsQuery$Builder");
                Object qb = qbCls.getConstructor().newInstance();
                Object query = qbCls.getMethod("build").invoke(qb);
                List<?> res = (List<?>) batGetUsageStats.invoke(batteryStatsSvc, Collections.singletonList(query));
                if (res != null && !res.isEmpty()) {
                    Object stats = res.get(0);
                    List<?> consumers = (List<?>) stats.getClass().getMethod("getUidBatteryConsumers").invoke(stats);
                    if (consumers != null) {
                        for (Object u : consumers) {
                            double mah = (Double) u.getClass().getMethod("getConsumedPower").invoke(u);
                            if (mah > 0.01) {
                                int uid = (Integer) u.getClass().getMethod("getUid").invoke(u);
                                out.printf(Locale.US, "BAT\t%d\t%.3f\n", uid, mah);
                            }
                        }
                    }
                    try { stats.getClass().getMethod("close").invoke(stats); } catch (Throwable ignored) {}
                }
            } catch (Throwable ignored) {}
        }
    }

    private void dumpOne(String pkg, PrintStream out) throws Exception {
        long flags = MATCH_UNINSTALLED_PACKAGES | MATCH_DISABLED_COMPONENTS | MATCH_ARCHIVED_PACKAGES | GET_PERMISSIONS | GET_ACTIVITIES;
        PackageInfo pi = (PackageInfo) pmGetPackageInfo.invoke(pmSvc, pkg, flags, 0);
        if (pi == null || pi.applicationInfo == null) {
            out.println("GONE\t" + pkg);
            return;
        }
        Set<String> wl = new HashSet<>();
        try {
            if (Boolean.TRUE.equals(idleIsWhitelistApp.invoke(deviceIdleSvc, pkg))) {
                wl.add(pkg);
            }
        } catch (Throwable ignored) {}
        Map<Integer, Integer> uidNetPolicy = new HashMap<>();
        boolean emitted = dumpSinglePackage(pi, wl, uidNetPolicy, out);
        if (!emitted) {
            out.println("GONE\t" + pkg);
        }
    }

    private boolean dumpSinglePackage(PackageInfo pi, Set<String> whitelist,
                                      Map<Integer, Integer> uidNetPolicy, PrintStream out) {
        ApplicationInfo ai = pi.applicationInfo;
        if (ai == null) return false;
        String pkg = pi.packageName;
        int uid = ai.uid;

        boolean hidden = false;
        try { hidden = (Boolean) pmGetHidden.invoke(pmSvc, pkg, 0); } catch (Throwable ignored) {}

        boolean archived = false;
        try {
            Method isArch = ai.getClass().getMethod("isArchived");
            archived = (Boolean) isArch.invoke(ai);
        } catch (Throwable ignored) {
            try {
                archived = ai.getClass().getField("isArchived").getBoolean(ai);
            } catch (Throwable ignored2) {}
        }

        boolean installed = (ai.flags & ApplicationInfo.FLAG_INSTALLED) != 0;
        if (!installed && !hidden && !archived) {
            return false; // genuinely uninstalled stub for user 0
        }

        boolean suspended = false;
        try { suspended = (Boolean) pmIsSuspended.invoke(pmSvc, pkg, 0); } catch (Throwable ignored) {}

        boolean notif = true;
        try { notif = (Boolean) notifAreEnabled.invoke(notifSvc, pkg, uid); } catch (Throwable ignored) {}

        Integer policyObj = uidNetPolicy.get(uid);
        if (policyObj == null) {
            int pol = 0;
            try { pol = (Integer) netGetUidPolicy.invoke(netPolicySvc, uid); } catch (Throwable ignored) {}
            policyObj = pol;
            uidNetPolicy.put(uid, pol);
        }

        int bgMode;
        if (whitelist.contains(pkg)) {
            bgMode = 2; // Unrestricted
        } else {
            int bgOp = AppOpsManager.MODE_ALLOWED;
            try { bgOp = (Integer) appOpsCheckOp.invoke(appOpsSvc, OP_RUN_ANY_IN_BACKGROUND, uid, pkg); } catch (Throwable ignored) {}
            bgMode = (bgOp == AppOpsManager.MODE_IGNORED || bgOp == AppOpsManager.MODE_ERRORED) ? 0 : 1;
        }

        boolean manageUnused = true;
        try {
            int unOp = (Integer) appOpsCheckOp.invoke(appOpsSvc, OP_AUTO_REVOKE, uid, pkg);
            manageUnused = (unOp != AppOpsManager.MODE_IGNORED && unOp != AppOpsManager.MODE_ERRORED);
        } catch (Throwable ignored) {}

        int advDecl = 0;
        int advGrant = 0;
        Set<String> reqPerms = null;
        if (pi.requestedPermissions != null && pi.requestedPermissions.length > 0) {
            reqPerms = new HashSet<>(pi.requestedPermissions.length * 2);
            Collections.addAll(reqPerms, pi.requestedPermissions);
        }
        boolean supportsPip = false;
        if (pi.activities != null) {
            for (android.content.pm.ActivityInfo act : pi.activities) {
                if ((act.flags & FLAG_SUPPORTS_PIP) != 0) {
                    supportsPip = true;
                    break;
                }
            }
        }
        for (int i = 0; i < ADV_OPS.length; i++) {
            boolean declared;
            if (i == 3) {
                declared = supportsPip;
            } else if (i == 4) {
                declared = reqPerms != null && (reqPerms.contains(ADV_PERMS[i])
                    || reqPerms.contains("android.permission.USE_EXACT_ALARM"));
            } else {
                declared = reqPerms != null && reqPerms.contains(ADV_PERMS[i]);
            }
            if (declared) {
                advDecl |= (1 << i);
                try {
                    int m = (Integer) appOpsCheckOp.invoke(appOpsSvc, ADV_OPS[i], uid, pkg);
                    if (m == AppOpsManager.MODE_ALLOWED) {
                        advGrant |= (1 << i);
                    }
                } catch (Throwable ignored) {}
            }
        }

        boolean isSystem = (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        boolean isUpdatedSys = (ai.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
        String verName = pi.versionName == null ? "" : pi.versionName.replace('\t', ' ').replace('\n', ' ');

        out.printf(Locale.US,
            "PKG\t%s\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%s\n",
            pkg, uid,
            isSystem ? 1 : 0,
            isUpdatedSys ? 1 : 0,
            ai.enabled ? 1 : 0,
            hidden ? 1 : 0,
            suspended ? 1 : 0,
            archived ? 1 : 0,
            notif ? 1 : 0,
            policyObj,
            bgMode,
            manageUnused ? 1 : 0,
            advDecl,
            advGrant,
            pi.getLongVersionCode(),
            pi.firstInstallTime,
            pi.lastUpdateTime,
            verName
        );
        return true;
    }

    private static String sanitizePkg(String pkg) {
        if (pkg == null || !pkg.matches("[a-zA-Z0-9._]+")) {
            throw new IllegalArgumentException("Invalid package name: " + pkg);
        }
        return pkg;
    }

    private static String execShell(String cmd) throws Exception {
        Process proc = new ProcessBuilder("sh", "-c", cmd).redirectErrorStream(true).start();
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), "UTF-8"))) {
            String l;
            while ((l = br.readLine()) != null) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(l);
            }
        }
        proc.waitFor();
        return sb.toString();
    }
}
