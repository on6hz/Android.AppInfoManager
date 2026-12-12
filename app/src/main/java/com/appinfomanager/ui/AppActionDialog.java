package com.appinfomanager.ui;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.appinfomanager.data.AppRepository;
import com.appinfomanager.data.SettingsNavigator;
import com.appinfomanager.model.AppEntry;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Executor;

/**
 * Compact English Material You bottom sheet: View metadata, Functions, and Open Settings jumps.
 * Strictly monochrome / zero emoji.
 */
public class AppActionDialog {

    public interface ActionHost {
        void runRootOp(String progressLabel, Runnable op, Runnable onSuccess);
        void onAppRemoved(AppEntry entry);
        void onAppChanged(AppEntry entry);
        void onExternalJump(String pkg);
    }

    public static void show(Context ctx, ThemePalette pal, AppRepository repo,
                            AppEntry e, String trafficRangeLabel, Executor bg, ActionHost host) {
        Dialog dlg = new Dialog(ctx);
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE);

        int dp4 = ThemePalette.dp(ctx, 4);
        int dp8 = ThemePalette.dp(ctx, 8);
        int dp12 = ThemePalette.dp(ctx, 12);
        int dp16 = ThemePalette.dp(ctx, 16);

        ScrollView scroll = new ScrollView(ctx);
        scroll.setBackground(ThemePalette.topRounded(pal.surface, ThemePalette.dp(ctx, 20)));

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp16, dp12, dp16, dp16);

        // Drag handle indicator
        View handle = new View(ctx);
        handle.setBackground(ThemePalette.pill(pal.outline, 0, 0, dp4));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(ThemePalette.dp(ctx, 36), dp4);
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp12;
        root.addView(handle, hlp);

        // --- VIEW HEADER ---
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        ImageView icon = new ImageView(ctx);
        icon.setImageDrawable(repo.getIcon(e.packageName));
        int iconSize = ThemePalette.dp(ctx, 40);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(iconSize, iconSize);
        ilp.rightMargin = dp12;
        header.addView(icon, ilp);

        LinearLayout titles = new LinearLayout(ctx);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        String tags = e.getStatusTags();
        TextView tvName = new TextView(ctx);
        tvName.setText(tags.isEmpty() ? e.label : (e.label + "  " + tags));
        tvName.setTextSize(16f);
        tvName.setTypeface(null, Typeface.BOLD);
        tvName.setTextColor(e.selected ? pal.purpleText : pal.onSurface);
        tvName.setMaxLines(2);
        tvName.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(tvName);

        TextView tvPkg = new TextView(ctx);
        tvPkg.setText(e.packageName + "  [copy]");
        tvPkg.setTextSize(12f);
        tvPkg.setTextColor(pal.onSurfaceMuted);
        tvPkg.setSingleLine(true);
        tvPkg.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        tvPkg.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("package", e.packageName));
                Toast.makeText(ctx, "Copied: " + e.packageName, Toast.LENGTH_SHORT).show();
            }
        });
        titles.addView(tvPkg);
        header.addView(titles);
        root.addView(header);

        // View metadata card
        LinearLayout metaCard = new LinearLayout(ctx);
        metaCard.setOrientation(LinearLayout.VERTICAL);
        metaCard.setPadding(dp12, dp8, dp12, dp8);
        metaCard.setBackground(ThemePalette.pill(pal.surfaceHigh, 0, 0, dp12));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.topMargin = dp12;
        metaCard.setLayoutParams(mlp);

        String typeStr = e.isSystem ? (e.isUpdatedSystem ? "System (updated)" : "System") : "User";
        String verStr = String.format(Locale.US, "Version: %s (%d)  |  UID %d  |  %s",
            e.versionName.isEmpty() ? "-" : e.versionName,
            e.versionCode, e.uid, typeStr);
        metaCard.addView(makeMetaLine(ctx, verStr, pal.onSurface, false));

        // Installed from (clickable store jump when supported)
        boolean storeJump = e.hasStoreJump();
        String srcStr = "Installed from: " + e.installerLabel + (storeJump ? "  -> Open store" : "");
        TextView tvSrc = makeMetaLine(ctx, srcStr, storeJump ? pal.primary : pal.onSurfaceMuted, storeJump);
        if (storeJump) {
            tvSrc.setOnClickListener(v -> {
                dlg.dismiss();
                host.onExternalJump(e.packageName);
                SettingsNavigator.openStorePage(ctx, e);
            });
        }
        metaCard.addView(tvSrc);

        String netBatStr = String.format(Locale.US, "Usage (%s): Wi-Fi %s  |  Mobile %s  |  Bat %s (%.1f mAh)",
            trafficRangeLabel,
            e.trafficLoaded ? AppRepository.formatBytesShort(e.wifiBytes) : "...",
            e.trafficLoaded ? AppRepository.formatBytesShort(e.mobileBytes) : "...",
            e.rootDataLoaded ? AppRepository.formatBatteryShort(e.batteryPct, e.batteryMah) : "...",
            e.batteryMah);
        metaCard.addView(makeMetaLine(ctx, netBatStr, pal.onSurfaceMuted, false));

        String szStr = e.storageLoaded
            ? String.format(Locale.US, "Storage: Total %s (App %s | Data %s | Cache %s)",
                AppRepository.formatBytesShort(e.sizeTotalBytes),
                AppRepository.formatBytesShort(e.sizeAppBytes),
                AppRepository.formatBytesShort(e.sizeDataBytes),
                AppRepository.formatBytesShort(e.sizeCacheBytes))
            : "Storage: loading...";
        metaCard.addView(makeMetaLine(ctx, szStr, pal.onSurfaceMuted, false));
        root.addView(metaCard);

        // --- FUNCTIONS SECTION ---
        root.addView(makeSectionHeader(ctx, pal, "Functions"));

        List<ActionItem> funcs = new ArrayList<>();
        if (e.hasLaunchIntent && e.isEnabled && !e.isHidden && !e.isSuspended) {
            funcs.add(new ActionItem("Run", false, () -> {
                dlg.dismiss();
                SettingsNavigator.launchApp(ctx, e.packageName);
            }));
        }
        funcs.add(new ActionItem("Force stop", false, () -> {
            dlg.dismiss();
            host.runRootOp("Force stop", () -> {
                try { repo.forceStop(e); } catch (Exception ex) { throw new RuntimeException(ex); }
            }, () -> Toast.makeText(ctx, "Stopped " + e.label, Toast.LENGTH_SHORT).show());
        }));
        funcs.add(new ActionItem("Clear cache", false, () -> {
            dlg.dismiss();
            host.runRootOp("Clear cache", () -> {
                try { repo.clearCache(e); } catch (Exception ex) { throw new RuntimeException(ex); }
            }, () -> {
                host.onAppChanged(e);
                Toast.makeText(ctx, "Cleared cache: " + e.label, Toast.LENGTH_SHORT).show();
            });
        }));
        funcs.add(new ActionItem("Clear storage", true, () -> confirm(ctx, "Clear all storage?",
            "Delete all user data and logins for " + e.label + " (" + e.packageName + ")?", () -> {
                dlg.dismiss();
                host.runRootOp("Clear storage", () -> {
                    try { repo.clearData(e); } catch (Exception ex) { throw new RuntimeException(ex); }
                }, () -> {
                    host.onAppChanged(e);
                    Toast.makeText(ctx, "Cleared storage: " + e.label, Toast.LENGTH_SHORT).show();
                });
            })));
        funcs.add(new ActionItem(e.isEnabled ? "Disable" : "Enable", false, () -> {
            boolean next = !e.isEnabled;
            dlg.dismiss();
            host.runRootOp(next ? "Enable" : "Disable", () -> {
                try { repo.setEnabled(e, next); } catch (Exception ex) { throw new RuntimeException(ex); }
            }, () -> host.onAppChanged(e));
        }));
        funcs.add(new ActionItem(e.isSuspended ? "Unsuspend" : "Suspend", false, () -> {
            boolean next = !e.isSuspended;
            dlg.dismiss();
            host.runRootOp(next ? "Suspend" : "Unsuspend", () -> {
                try { repo.setSuspended(e, next); } catch (Exception ex) { throw new RuntimeException(ex); }
            }, () -> host.onAppChanged(e));
        }));
        funcs.add(new ActionItem(e.isHidden ? "Unhide" : "Hide", false, () -> {
            boolean next = !e.isHidden;
            dlg.dismiss();
            host.runRootOp(next ? "Hide" : "Unhide", () -> {
                try { repo.setHidden(e, next); } catch (Exception ex) { throw new RuntimeException(ex); }
            }, () -> host.onAppChanged(e));
        }));
        if (!e.isSystem && !e.isArchived) {
            funcs.add(new ActionItem("Archive", false, () -> confirm(ctx, "Archive app?",
                "Free APK storage while preserving user data for " + e.label + " (Android 15 Archive)?", () -> {
                    dlg.dismiss();
                    host.runRootOp("Archive", () -> {
                        try { repo.archive(e); } catch (Exception ex) { throw new RuntimeException(ex); }
                    }, () -> host.onAppChanged(e));
                })));
        }
        funcs.add(new ActionItem("Uninstall", true, () -> confirm(ctx, "Uninstall app?",
            "Uninstall " + e.label + " (" + e.packageName + ")?"
                + (e.isSystem ? "\n(System app will be uninstalled for user 0 only.)" : ""), () -> {
                dlg.dismiss();
                host.runRootOp("Uninstall", () -> {
                    try { repo.uninstall(e); } catch (Exception ex) { throw new RuntimeException(ex); }
                }, () -> host.onAppRemoved(e));
            })));
        if (e.hasAdditionalSettings) {
            funcs.add(new ActionItem("App settings", false, () -> {
                dlg.dismiss();
                host.onExternalJump(e.packageName);
                SettingsNavigator.openAdditionalSettings(ctx, e.packageName);
            }));
        }

        root.addView(buildButtonGrid(ctx, pal, funcs, 3));

        // --- OPEN SECTION ---
        root.addView(makeSectionHeader(ctx, pal, "Open System Page"));

        List<ActionItem> opens = new ArrayList<>();
        opens.add(new ActionItem("App Info", false, () -> {
            dlg.dismiss();
            host.onExternalJump(e.packageName);
            SettingsNavigator.openAppInfo(ctx, e.packageName);
        }));
        opens.add(new ActionItem("Notifications", false, () -> {
            dlg.dismiss();
            host.onExternalJump(e.packageName);
            SettingsNavigator.openNotifications(ctx, e.packageName);
        }));
        opens.add(new ActionItem("Permissions", false, () -> {
            dlg.dismiss();
            host.onExternalJump(e.packageName);
            SettingsNavigator.openPermissions(ctx, e.packageName, repo.getRoot(), bg);
        }));
        opens.add(new ActionItem("Language", false, () -> {
            dlg.dismiss();
            host.onExternalJump(e.packageName);
            SettingsNavigator.openLanguage(ctx, e.packageName);
        }));
        opens.add(new ActionItem("Open by default", false, () -> {
            dlg.dismiss();
            host.onExternalJump(e.packageName);
            SettingsNavigator.openByDefault(ctx, e.packageName);
        }));
        if (SettingsNavigator.hasScreenTimeSupport(ctx)) {
            opens.add(new ActionItem("Screen time", false, () -> {
                dlg.dismiss();
                host.onExternalJump(e.packageName);
                SettingsNavigator.openScreenTime(ctx, e.packageName, repo.getRoot(), bg);
            }));
        }

        root.addView(buildButtonGrid(ctx, pal, opens, 3));

        scroll.addView(root);
        dlg.setContentView(scroll);

        Window w = dlg.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
        }
        dlg.show();
    }

    private static class ActionItem {
        final String label;
        final boolean danger;
        final Runnable action;

        ActionItem(String label, boolean danger, Runnable action) {
            this.label = label;
            this.danger = danger;
            this.action = action;
        }
    }

    private static LinearLayout buildButtonGrid(Context ctx, ThemePalette pal, List<ActionItem> items, int cols) {
        LinearLayout grid = new LinearLayout(ctx);
        grid.setOrientation(LinearLayout.VERTICAL);
        int gap = ThemePalette.dp(ctx, 6);
        int pv = ThemePalette.dp(ctx, 9);
        int r = ThemePalette.dp(ctx, 10);

        for (int i = 0; i < items.size(); i += cols) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i > 0) rlp.topMargin = gap;
            row.setLayoutParams(rlp);

            for (int c = 0; c < cols; c++) {
                int idx = i + c;
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (c > 0) blp.leftMargin = gap;
                if (idx < items.size()) {
                    ActionItem item = items.get(idx);
                    TextView btn = new TextView(ctx);
                    btn.setText(item.label);
                    btn.setTextSize(12.5f);
                    btn.setGravity(Gravity.CENTER);
                    btn.setSingleLine(true);
                    btn.setEllipsize(TextUtils.TruncateAt.END);
                    btn.setPadding(gap, pv, gap, pv);
                    btn.setTextColor(item.danger ? pal.danger : pal.onSurface);
                    btn.setBackground(ThemePalette.pill(
                        item.danger ? pal.excludeBg : pal.surfaceHigh, 0, 0, r));
                    btn.setOnClickListener(v -> item.action.run());
                    row.addView(btn, blp);
                } else {
                    View spacer = new View(ctx);
                    row.addView(spacer, blp);
                }
            }
            grid.addView(row);
        }
        return grid;
    }

    private static TextView makeMetaLine(Context ctx, String text, int color, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(12f);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(null, Typeface.BOLD);
        tv.setPadding(0, ThemePalette.dp(ctx, 2), 0, ThemePalette.dp(ctx, 2));
        return tv;
    }

    private static TextView makeSectionHeader(Context ctx, ThemePalette pal, String title) {
        TextView tv = new TextView(ctx);
        tv.setText(title);
        tv.setTextSize(11.5f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(pal.primary);
        tv.setPadding(0, ThemePalette.dp(ctx, 12), 0, ThemePalette.dp(ctx, 6));
        return tv;
    }

    private static void confirm(Context ctx, String title, String msg, Runnable yes) {
        new AlertDialog.Builder(ctx)
            .setTitle(title)
            .setMessage(msg)
            .setPositiveButton("Confirm", (d, w) -> yes.run())
            .setNegativeButton("Cancel", null)
            .show();
    }
}
