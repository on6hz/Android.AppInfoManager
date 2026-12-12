package com.appinfomanager.model;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public enum ColumnDef {
    NOTIF      ("N",   "All app notifications",            Kind.BOOL,     38, -1),
    NET_ALL    ("Net", "Allow network access (LOS)",       Kind.BOOL,     40, -1),
    NET_WIFI   ("W",   "Allow Wi-Fi data (LOS)",           Kind.BOOL,     36, -1),
    NET_CELL   ("M",   "Allow cellular data (LOS)",        Kind.BOOL,     36, -1),
    NET_VPN    ("V",   "Allow VPN data (LOS)",             Kind.BOOL,     36, -1),
    NET_BG     ("Bg",  "Background data",                  Kind.BOOL,     38, -1),
    NET_UNR    ("Un",  "Unrestricted data usage",          Kind.BOOL,     38, -1),
    BAT_MODE   ("Bat", "Background usage (Off/Opt/Unr)",   Kind.TRISTATE, 40, -1),
    UNUSED     ("Unu", "Manage app if unused",             Kind.BOOL,     40, -1),
    STAT_WIFI  ("W-D", "Wi-Fi data usage (cycle)",         Kind.STAT_NET, 54, -1),
    STAT_MOB   ("M-D", "Mobile data usage (cycle)",        Kind.STAT_NET, 54, -1),
    STAT_BAT   ("B%",  "Battery usage (since charge)",     Kind.STAT_BAT, 48, -1),
    SZ_TOTAL   ("Tot", "Total storage size",               Kind.STAT_SZ,  52, -1),
    SZ_APP     ("Apk", "App size",                         Kind.STAT_SZ,  50, -1),
    SZ_DATA    ("Dat", "User data size",                   Kind.STAT_SZ,  50, -1),
    SZ_CACHE   ("Cch", "Cache size",                       Kind.STAT_SZ,  50, -1),
    ADV_OVR    ("Ovr", "Display over other apps",          Kind.ADV,      40, AppEntry.ADV_OVR),
    ADV_SYS    ("Sys", "Modify system settings",           Kind.ADV,      40, AppEntry.ADV_SYS),
    ADV_APK    ("Ins", "Install unknown apps",             Kind.ADV,      40, AppEntry.ADV_APK),
    ADV_PIP    ("PiP", "Picture-in-picture",               Kind.ADV,      40, AppEntry.ADV_PIP),
    ADV_ALM    ("Alm", "Alarms & reminders",               Kind.ADV,      40, AppEntry.ADV_ALM),
    ADV_FIL    ("Fil", "All files access",                 Kind.ADV,      40, AppEntry.ADV_FIL),
    ADV_USG    ("Usg", "Usage access",                     Kind.ADV,      40, AppEntry.ADV_USG),
    ADV_FSI    ("Fsi", "Full-screen intent",               Kind.ADV,      40, AppEntry.ADV_FSI);

    public enum Kind { BOOL, TRISTATE, STAT_NET, STAT_BAT, STAT_SZ, ADV }

    public final String symbol;
    public final String title;
    public final Kind kind;
    public final int widthDp;
    public final int advIndex;

    ColumnDef(String symbol, String title, Kind kind, int widthDp, int advIndex) {
        this.symbol = symbol;
        this.title = title;
        this.kind = kind;
        this.widthDp = widthDp;
        this.advIndex = advIndex;
    }

    public boolean isToggleable() {
        return kind == Kind.BOOL || kind == Kind.TRISTATE || kind == Kind.ADV;
    }

    public boolean isStat() {
        return kind == Kind.STAT_NET || kind == Kind.STAT_BAT || kind == Kind.STAT_SZ;
    }

    public static List<ColumnDef> presetCore() {
        return Arrays.asList(NOTIF, NET_ALL, NET_WIFI, NET_CELL, NET_VPN, BAT_MODE, UNUSED,
            STAT_WIFI, STAT_MOB, STAT_BAT, SZ_TOTAL);
    }

    public static List<ColumnDef> presetNetwork() {
        return Arrays.asList(NET_ALL, NET_WIFI, NET_CELL, NET_VPN, NET_BG, NET_UNR, STAT_WIFI, STAT_MOB);
    }

    public static List<ColumnDef> presetStorage() {
        return Arrays.asList(SZ_TOTAL, SZ_APP, SZ_DATA, SZ_CACHE, UNUSED);
    }

    public static List<ColumnDef> presetAll(int activeAdvMask) {
        List<ColumnDef> list = new ArrayList<>();
        for (ColumnDef c : values()) {
            if (c.kind == Kind.ADV && activeAdvMask != 0 && (activeAdvMask & (1 << c.advIndex)) == 0) {
                continue;
            }
            list.add(c);
        }
        return list;
    }

    /** Preserves exact custom column order! */
    public static String serializeOrder(List<ColumnDef> cols) {
        StringBuilder sb = new StringBuilder();
        for (ColumnDef c : cols) {
            if (sb.length() > 0) sb.append(',');
            sb.append(c.name());
        }
        return sb.toString();
    }

    /** Deserializes preserving exact saved order! */
    public static List<ColumnDef> deserializeOrder(String csv) {
        List<ColumnDef> list = new ArrayList<>();
        if (csv != null && !csv.isEmpty()) {
            for (String s : csv.split(",")) {
                try {
                    ColumnDef c = valueOf(s.trim());
                    if (!list.contains(c)) list.add(c);
                } catch (IllegalArgumentException ignored) {}
            }
        }
        if (list.isEmpty()) list.addAll(presetCore());
        return list;
    }
}
