package com.appinfomanager.ui;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;

/**
 * Resolves native Android 15 Material You (Monet) dynamic color tokens with zero third-party deps.
 * All table toggle symbols (check/cross/circle) are strictly monochrome (no color, no emoji).
 */
public class ThemePalette {
    public final boolean dark;
    public final int bg;
    public final int surface;
    public final int surfaceHigh;
    public final int headerBg;
    public final int onSurface;
    public final int onSurfaceMuted;
    public final int primary;
    public final int onPrimary;
    public final int primaryContainer;
    public final int onPrimaryContainer;
    public final int outline;
    public final int divider;

    // Strictly monochrome symbol tones (differentiated by contrast & weight only)
    public final int symStrong;
    public final int symMuted;
    public final int symFaint;

    // Purple batch selection colors
    public final int purpleText;
    public final int purpleRowBg;
    public final int purpleBarBg;
    public final int purpleBarText;

    // Filter chip exclude / destructive actions
    public final int excludeBg;
    public final int excludeText;
    public final int danger;

    public ThemePalette(Context ctx) {
        int uiMode = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        this.dark = (uiMode == Configuration.UI_MODE_NIGHT_YES);

        if (dark) {
            bg                 = sysColor(ctx, android.R.color.system_surface_dark, 0xFF121316);
            surface            = sysColor(ctx, android.R.color.system_surface_container_dark, 0xFF1B1D22);
            surfaceHigh        = sysColor(ctx, android.R.color.system_surface_container_high_dark, 0xFF252830);
            headerBg           = sysColor(ctx, android.R.color.system_surface_container_highest_dark, 0xFF2B2E38);
            onSurface          = sysColor(ctx, android.R.color.system_on_surface_dark, 0xFFE6E6EC);
            onSurfaceMuted     = sysColor(ctx, android.R.color.system_on_surface_variant_dark, 0xFFA2A6B3);
            primary            = sysColor(ctx, android.R.color.system_primary_dark, 0xFFAEC6FF);
            onPrimary          = sysColor(ctx, android.R.color.system_on_primary_dark, 0xFF102A57);
            primaryContainer   = sysColor(ctx, android.R.color.system_primary_container_dark, 0xFF294370);
            onPrimaryContainer = sysColor(ctx, android.R.color.system_on_primary_container_dark, 0xFFD9E2FF);
            outline            = sysColor(ctx, android.R.color.system_outline_variant_dark, 0xFF3E424D);
            divider            = 0x26FFFFFF;

            symStrong          = onSurface;
            symMuted           = 0xFF727683;
            symFaint           = 0xFF3A3E48;

            purpleText         = 0xFFD0A8FF;
            purpleRowBg        = 0x339C4DFF;
            purpleBarBg        = 0xFF4A1E8A;
            purpleBarText      = 0xFFF3E8FF;

            excludeBg          = 0x44EF5350;
            excludeText        = 0xFFFFB4AB;
            danger             = 0xFFFF8A80;
        } else {
            bg                 = sysColor(ctx, android.R.color.system_surface_light, 0xFFF8F9FC);
            surface            = sysColor(ctx, android.R.color.system_surface_container_light, 0xFFEEF0F6);
            surfaceHigh        = sysColor(ctx, android.R.color.system_surface_container_high_light, 0xFFE4E7F0);
            headerBg           = sysColor(ctx, android.R.color.system_surface_container_highest_light, 0xFFDDE1EC);
            onSurface          = sysColor(ctx, android.R.color.system_on_surface_light, 0xFF191C22);
            onSurfaceMuted     = sysColor(ctx, android.R.color.system_on_surface_variant_light, 0xFF5A6070);
            primary            = sysColor(ctx, android.R.color.system_primary_light, 0xFF345CA8);
            onPrimary          = sysColor(ctx, android.R.color.system_on_primary_light, 0xFFFFFFFF);
            primaryContainer   = sysColor(ctx, android.R.color.system_primary_container_light, 0xFFD9E2FF);
            onPrimaryContainer = sysColor(ctx, android.R.color.system_on_primary_container_light, 0xFF001945);
            outline            = sysColor(ctx, android.R.color.system_outline_variant_light, 0xFFC4C8D4);
            divider            = 0x1E000000;

            symStrong          = onSurface;
            symMuted           = 0xFF9EA4B3;
            symFaint           = 0xFFD0D4DE;

            purpleText         = 0xFF6A1B9A;
            purpleRowBg        = 0x227C4DFF;
            purpleBarBg        = 0xFF6A1B9A;
            purpleBarText      = 0xFFFFFFFF;

            excludeBg          = 0x33D32F2F;
            excludeText        = 0xFFB71C1C;
            danger             = 0xFFC62828;
        }
    }

    private static int sysColor(Context ctx, int resId, int fallback) {
        try {
            return ctx.getColor(resId);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    public static int dp(Context ctx, float dp) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics()));
    }

    public static GradientDrawable pill(int fill, int stroke, int strokePx, float radiusPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        if (strokePx > 0) gd.setStroke(strokePx, stroke);
        return gd;
    }

    public static GradientDrawable topRounded(int fill, float radiusPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadii(new float[] { radiusPx, radiusPx, radiusPx, radiusPx, 0, 0, 0, 0 });
        return gd;
    }

    public static int withAlpha(int color, int alpha) {
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color));
    }
}
