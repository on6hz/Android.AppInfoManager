package com.appinfomanager.data;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.provider.Settings;
import android.widget.Toast;

import com.appinfomanager.model.AppEntry;
import com.appinfomanager.model.ColumnDef;
import com.appinfomanager.root.RootClient;

import java.util.List;
import java.util.concurrent.Executor;

public class SettingsNavigator {

    public static void launchApp(Context ctx, String pkg) {
        Intent i = ctx.getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } else {
            Toast.makeText(ctx, "No launcher activity", Toast.LENGTH_SHORT).show();
        }
    }

    public static void openAppInfo(Context ctx, String pkg) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        safeStart(ctx, i);
    }

    public static void openNotifications(Context ctx, String pkg) {
        Intent i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        i.putExtra(Settings.EXTRA_APP_PACKAGE, pkg);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!safeStart(ctx, i)) openAppInfo(ctx, pkg);
    }

    public static void openPermissions(Context ctx, String pkg, RootClient root, Executor bg) {
        bg.execute(() -> {
            try {
                root.shell("am start -a android.intent.action.MANAGE_APP_PERMISSIONS -e android.intent.extra.PACKAGE_NAME " + pkg);
            } catch (Throwable t) {
                openAppInfo(ctx, pkg);
            }
        });
    }

    public static void openLanguage(Context ctx, String pkg) {
        Intent i = new Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.parse("package:" + pkg));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!safeStart(ctx, i)) openAppInfo(ctx, pkg);
    }

    public static void openByDefault(Context ctx, String pkg) {
        Intent i = new Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, Uri.parse("package:" + pkg));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!safeStart(ctx, i)) openAppInfo(ctx, pkg);
    }

    public static void openAdditionalSettings(Context ctx, String pkg) {
        Intent i = new Intent(Intent.ACTION_APPLICATION_PREFERENCES);
        i.setPackage(pkg);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!safeStart(ctx, i)) {
            Toast.makeText(ctx, "No additional settings in app", Toast.LENGTH_SHORT).show();
        }
    }

    public static void openStorePage(Context ctx, AppEntry e) {
        Uri uri = Uri.parse("market://details?id=" + e.packageName);
        if (e.hasStoreJump()) {
            Intent targeted = new Intent(Intent.ACTION_VIEW, uri);
            targeted.setPackage(e.installerPackage);
            targeted.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (safeStart(ctx, targeted)) return;
        }
        Intent generic = new Intent(Intent.ACTION_VIEW, uri);
        generic.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (safeStart(ctx, generic)) return;

        Intent web = new Intent(Intent.ACTION_VIEW,
            Uri.parse("https://play.google.com/store/apps/details?id=" + e.packageName));
        web.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        safeStart(ctx, web);
    }

    public static boolean hasScreenTimeSupport(Context ctx) {
        Intent i = new Intent("android.settings.APP_USAGE_SETTINGS");
        List<ResolveInfo> ris = ctx.getPackageManager().queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY);
        return ris != null && !ris.isEmpty();
    }

    public static void openScreenTime(Context ctx, String pkg, RootClient root, Executor bg) {
        Intent i = new Intent("android.settings.APP_USAGE_SETTINGS");
        i.putExtra(Intent.EXTRA_PACKAGE_NAME, pkg);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (safeStart(ctx, i)) return;
        bg.execute(() -> {
            try {
                root.shell("am start -a android.settings.APP_USAGE_SETTINGS -e android.intent.extra.PACKAGE_NAME " + pkg);
            } catch (Throwable ignored) {}
        });
    }

    public static void openForColumn(Context ctx, AppEntry e, ColumnDef col, RootClient root, Executor bg) {
        String pkg = e.packageName;
        Uri pkgUri = Uri.parse("package:" + pkg);
        Intent i;
        switch (col) {
            case NOTIF:
                openNotifications(ctx, pkg);
                return;
            case ADV_OVR:
                i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri);
                break;
            case ADV_SYS:
                i = new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, pkgUri);
                break;
            case ADV_APK:
                i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkgUri);
                break;
            case ADV_ALM:
                i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkgUri);
                break;
            case ADV_FIL:
                i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkgUri);
                break;
            case ADV_USG:
                i = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, pkgUri);
                break;
            case ADV_FSI:
                i = new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkgUri);
                break;
            case ADV_PIP:
                i = new Intent("android.settings.PICTURE_IN_PICTURE_SETTINGS", pkgUri);
                break;
            default:
                openAppInfo(ctx, pkg);
                return;
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (!safeStart(ctx, i)) openAppInfo(ctx, pkg);
    }

    private static boolean safeStart(Context ctx, Intent intent) {
        try {
            ctx.startActivity(intent);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
