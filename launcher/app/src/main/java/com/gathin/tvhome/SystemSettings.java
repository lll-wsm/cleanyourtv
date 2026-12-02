package com.gathin.tvhome;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.provider.Settings;

/** The standard settings intent, or, when nothing usable answers it, the first vendor settings entry
 *  from settings_fallback_components whose activity is installed (Xiaomi China, TCL / FFALCON, Fire OS), else the
 *  AOSP TV settings app's main screen where it is installed. */
final class SystemSettings {
    private SystemSettings() {}

    /** settings_vendor_first: true makes the standard settings actions open the vendor's own settings app.
     *  Set once by MainActivity from the config; false keeps the stock behaviour. */
    static boolean vendorFirst;

    /** screensaver_vendor_first: true makes the idle clock, Back on Home and the remote's screensaver key
     *  open the vendor's own screensaver from screensaver_fallback_components. Set once by MainActivity
     *  from the config; false keeps the stock behaviour. */
    static boolean screensaverVendorFirst;

    static Intent intent(Context context, String action) {
        PackageManager pm = context.getPackageManager();
        Intent standard = new Intent(action);
        // A China-market TV answers the standard action with its AOSP TV settings, where Xiaomi's Account &
        // Security (the ADB switch) has no page; the theme can ask for the vendor app instead.
        if (vendorFirst) {
            Intent preferred = vendorIntent(context);
            if (preferred != null) return preferred;
        }
        ResolveInfo resolved = pm.resolveActivity(standard, PackageManager.MATCH_DEFAULT_ONLY);
        // Fire OS resolves the standard actions to a CTS compliance stub that opens nothing;
        // treat it as missing so the vendor fallback runs.
        if (resolved != null && !resolved.activityInfo.name.contains("CTSDummy")) return standard;
        Intent vendor = vendorIntent(context);
        if (vendor != null) return vendor;
        // Some firmware ships the AOSP TV settings app with no filter for the standard actions (HY300 Pro+
        // projector, rk3566, Android 14): open its main screen directly. Not a vendor entry, so the Settings
        // menu's "Native settings" row stays as it was.
        Intent aosp = new Intent().setComponent(AOSP_TV_SETTINGS);
        try {
            pm.getPackageInfo(AOSP_TV_SETTINGS.getPackageName(), 0);
            return aosp;
        } catch (PackageManager.NameNotFoundException e) {
            return standard;
        }
    }

    private static final ComponentName AOSP_TV_SETTINGS =
            new ComponentName("com.android.tv.settings", "com.android.tv.settings.MainSettings");

    /** The first vendor settings entry from settings_fallback_components whose activity is installed, or null
     *  when none is. China-market firmware keeps pages the AOSP TV settings has no row for -
     *  Xiaomi's Account & Security, where the ADB switch lives - in the vendor's own settings app;
     *  MainActivity's Settings menu offers it as "Native settings" while one is installed. */
    static Intent vendorIntent(Context context) {
        PackageManager pm = context.getPackageManager();
        for (String value : context.getResources().getStringArray(R.array.settings_fallback_components)) {
            ComponentName component = ComponentName.unflattenFromString(value);
            if (component == null) continue;
            // Check the activity, not only its package: two TCL entries share com.tcl.settings.
            ActivityInfo info;
            try {
                info = pm.getActivityInfo(component, 0);
            } catch (PackageManager.NameNotFoundException e) {
                continue;
            }
            if (!info.exported) continue;
            return new Intent().setComponent(component);
        }
        return null;
    }

    /** The TV's App info page for pkg, or null where the firmware has none (CVTE's settings app, #1202). */
    static Intent appInfo(Context context, String pkg) {
        Intent info = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + pkg));
        return context.getPackageManager().resolveActivity(info, PackageManager.MATCH_DEFAULT_ONLY) != null ? info : null;
    }

    /**
     * The TV's display or picture settings. On Xiaomi sets, the AOSP DISPLAY_SETTINGS action resolves to
     * an empty stub in DroidTvSettings; prefer Xiaomi's own PictureActivity where installed.
     */
    static Intent displayIntent(Context context) {
        ComponentName xiaomi = new ComponentName("com.android.tv.settings",
                "com.xiaomi.mitv.settings.picture.PictureActivity");
        if (context.getPackageManager().resolveActivity(new Intent().setComponent(xiaomi), 0) != null) {
            return new Intent().setComponent(xiaomi);
        }
        return intent(context, Settings.ACTION_DISPLAY_SETTINGS);
    }

    /**
     * The screensaver activity: the first installed entry from config.xml's screensaver_fallback_components
     * when screensaver_vendor_first is on (e.g. Xiaomi HyperOS / MIUI TV), else the AOSP TV screensaver
     * shortcut (Somnambulator), falling back to ClockActivity.
     */
    static Intent screensaverIntent(Context context) {
        PackageManager pm = context.getPackageManager();
        if (screensaverVendorFirst) {
            for (String value : context.getResources().getStringArray(R.array.screensaver_fallback_components)) {
                ComponentName component = ComponentName.unflattenFromString(value);
                if (component == null) continue;
                // Explicit resolveActivity() always succeeds, so check the package exists instead.
                try {
                    pm.getPackageInfo(component.getPackageName(), 0);
                } catch (PackageManager.NameNotFoundException e) {
                    continue;
                }
                Intent vendor = new Intent(Intent.ACTION_MAIN).setComponent(component);
                // The Xiaomi screensaver opens its saver view rather than the picker.
                vendor.putExtra("Source", "timeout");
                vendor.putExtra("show_saver_list", false);
                vendor.putExtra("show_widget_view", true);
                vendor.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                return vendor;
            }
        }
        Intent dream = new Intent(Intent.ACTION_MAIN)
                .setClassName("com.android.systemui", "com.android.systemui.Somnambulator");
        dream.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (pm.resolveActivity(dream, 0) != null) return dream;
        Intent clock = new Intent(context, ClockActivity.class);
        clock.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return clock;
    }
}
