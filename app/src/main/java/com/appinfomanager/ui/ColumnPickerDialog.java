package com.appinfomanager.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.appinfomanager.model.AppEntry;
import com.appinfomanager.model.ColumnDef;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * English Column Picker with presets + live column reordering (Up/Down, long-press Top/Bottom).
 */
public class ColumnPickerDialog {

    public interface Callback {
        void onColumnsSelected(List<ColumnDef> orderedSelected);
    }

    public static void show(Context ctx, ThemePalette pal, List<ColumnDef> currentOrdered,
                            List<AppEntry> allApps, int activeAdvMask, Callback cb) {
        int[] advCounts = new int[AppEntry.ADV_COUNT];
        for (AppEntry e : allApps) {
            for (int i = 0; i < AppEntry.ADV_COUNT; i++) {
                if (e.isAdvDeclared(i)) advCounts[i]++;
            }
        }

        // Maintain ordered list of ALL columns: active ones first (in saved order), then remaining
        final List<ColumnDef> order = new ArrayList<>();
        final Set<ColumnDef> checked = new LinkedHashSet<>(currentOrdered);
        for (ColumnDef c : currentOrdered) {
            if (!order.contains(c)) order.add(c);
        }
        for (ColumnDef c : ColumnDef.values()) {
            if (!order.contains(c)) order.add(c);
        }

        int dp4 = ThemePalette.dp(ctx, 4);
        int dp6 = ThemePalette.dp(ctx, 6);
        int dp8 = ThemePalette.dp(ctx, 8);
        int dp12 = ThemePalette.dp(ctx, 12);
        int dp16 = ThemePalette.dp(ctx, 16);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp12, dp8, dp12, dp6);

        TextView hint = new TextView(ctx);
        hint.setText("Check to show; tap ^ / v to reorder (long-press for top/bottom).");
        hint.setTextSize(11.5f);
        hint.setTextColor(pal.onSurfaceMuted);
        hint.setPadding(dp4, 0, dp4, dp8);
        root.addView(hint);

        // Presets row
        HorizontalScrollView presetScroll = new HorizontalScrollView(ctx);
        presetScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout presets = new LinearLayout(ctx);
        presets.setOrientation(LinearLayout.HORIZONTAL);
        presets.setPadding(0, 0, 0, dp8);

        ScrollView scroll = new ScrollView(ctx);
        LinearLayout listContainer = new LinearLayout(ctx);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(listContainer);

        final Runnable[] renderRef = new Runnable[1];
        renderRef[0] = () -> {
            listContainer.removeAllViews();
            int n = order.size();
            for (int i = 0; i < n; i++) {
                final int idx = i;
                final ColumnDef c = order.get(i);
                final boolean isOn = checked.contains(c);

                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp4, dp4 / 2, dp4, dp4 / 2);

                CheckBox box = new CheckBox(ctx);
                String label = "[" + c.symbol + "] " + c.title;
                if (c.kind == ColumnDef.Kind.ADV) {
                    int cnt = advCounts[c.advIndex];
                    label += " (" + cnt + ")";
                    if (cnt == 0) box.setAlpha(0.55f);
                }
                box.setText(label);
                box.setTextSize(13f);
                box.setSingleLine(true);
                box.setEllipsize(TextUtils.TruncateAt.END);
                box.setChecked(isOn);
                box.setOnCheckedChangeListener((bv, ch) -> {
                    if (ch) checked.add(c);
                    else checked.remove(c);
                });
                row.addView(box, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                // Move Up button (long-press = Move to Top)
                TextView btnUp = makeOrderBtn(ctx, pal, "^", idx > 0);
                btnUp.setOnClickListener(v -> {
                    if (idx > 0) {
                        Collections.swap(order, idx, idx - 1);
                        renderRef[0].run();
                    }
                });
                btnUp.setOnLongClickListener(v -> {
                    if (idx > 0) {
                        ColumnDef item = order.remove(idx);
                        order.add(0, item);
                        renderRef[0].run();
                    }
                    return true;
                });
                row.addView(btnUp);

                // Move Down button (long-press = Move to Bottom)
                TextView btnDn = makeOrderBtn(ctx, pal, "v", idx < n - 1);
                btnDn.setOnClickListener(v -> {
                    if (idx < order.size() - 1) {
                        Collections.swap(order, idx, idx + 1);
                        renderRef[0].run();
                    }
                });
                btnDn.setOnLongClickListener(v -> {
                    if (idx < order.size() - 1) {
                        ColumnDef item = order.remove(idx);
                        order.add(item);
                        renderRef[0].run();
                    }
                    return true;
                });
                row.addView(btnDn);

                listContainer.addView(row);
            }
        };

        presets.addView(makePresetBtn(ctx, pal, "Core", () -> {
            applyPreset(order, checked, ColumnDef.presetCore());
            renderRef[0].run();
        }));
        presets.addView(makePresetBtn(ctx, pal, "Network", () -> {
            applyPreset(order, checked, ColumnDef.presetNetwork());
            renderRef[0].run();
        }));
        presets.addView(makePresetBtn(ctx, pal, "Storage", () -> {
            applyPreset(order, checked, ColumnDef.presetStorage());
            renderRef[0].run();
        }));
        presets.addView(makePresetBtn(ctx, pal, "All+Adv", () -> {
            applyPreset(order, checked, ColumnDef.presetAll(activeAdvMask));
            renderRef[0].run();
        }));
        presets.addView(makePresetBtn(ctx, pal, "All", () -> {
            List<ColumnDef> all = new ArrayList<>();
            Collections.addAll(all, ColumnDef.values());
            applyPreset(order, checked, all);
            renderRef[0].run();
        }));
        presetScroll.addView(presets);
        root.addView(presetScroll);

        renderRef[0].run();
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ThemePalette.dp(ctx, 400));
        root.addView(scroll, slp);

        new AlertDialog.Builder(ctx)
            .setTitle("Columns & Order")
            .setView(root)
            .setPositiveButton("Apply", (d, w) -> {
                List<ColumnDef> result = new ArrayList<>();
                for (ColumnDef c : order) {
                    if (checked.contains(c)) result.add(c);
                }
                if (result.isEmpty()) result.add(ColumnDef.NOTIF);
                cb.onColumnsSelected(result);
            })
            .setNegativeButton("Cancel", null)
            .show();
    }

    private static void applyPreset(List<ColumnDef> order, Set<ColumnDef> checked, List<ColumnDef> preset) {
        checked.clear();
        checked.addAll(preset);
        order.clear();
        order.addAll(preset);
        for (ColumnDef c : ColumnDef.values()) {
            if (!order.contains(c)) order.add(c);
        }
    }

    private static TextView makeOrderBtn(Context ctx, ThemePalette pal, String sym, boolean enabled) {
        TextView tv = new TextView(ctx);
        tv.setText(sym);
        tv.setTextSize(13f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(enabled ? pal.onSurface : pal.symFaint);
        tv.setEnabled(enabled);
        int w = ThemePalette.dp(ctx, 30);
        int h = ThemePalette.dp(ctx, 28);
        tv.setBackground(ThemePalette.pill(pal.surfaceHigh, 0, 0, ThemePalette.dp(ctx, 6)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.leftMargin = ThemePalette.dp(ctx, 4);
        tv.setLayoutParams(lp);
        return tv;
    }

    private static TextView makePresetBtn(Context ctx, ThemePalette pal, String text, Runnable onClick) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(12f);
        tv.setTextColor(pal.onPrimaryContainer);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        int ph = ThemePalette.dp(ctx, 10);
        int pv = ThemePalette.dp(ctx, 6);
        tv.setPadding(ph, pv, ph, pv);
        tv.setBackground(ThemePalette.pill(pal.primaryContainer, 0, 0, ThemePalette.dp(ctx, 14)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = ThemePalette.dp(ctx, 6);
        tv.setLayoutParams(lp);
        tv.setOnClickListener(v -> onClick.run());
        return tv;
    }
}
