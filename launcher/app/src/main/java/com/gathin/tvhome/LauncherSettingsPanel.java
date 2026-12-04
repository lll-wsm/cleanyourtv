package com.gathin.tvhome;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.provider.Settings;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Launcher settings controller shared by the floating drawer over Home and LauncherSettingsActivity.
 */
final class LauncherSettingsPanel {
    enum ChangeType {
        CLOCK,
        DOCK_OPACITY,
        WALLPAPER,
        LAYOUT,
        ALL
    }

    interface Host {
        void onSettingChanged(ChangeType type);
        void onReorder();
        void onClosed();
    }

    private static final String VIDEO_WALLPAPER_KEY = "video_wallpaper";
    static final int[] COLUMN_VALUES = {4, 5, 6, 7, 8, 10, 12};
    private static final int[] DOCK_OPACITIES = {100, 70, 50, 30, 0};
    private static final String[] CLOCK_FORMATS = {"system", "12", "24"};

    private final Activity activity;
    private final View root;
    private final Host host;
    private final boolean floating;
    private final SharedPreferences choices;

    private final TextView[] columnChoices = new TextView[COLUMN_VALUES.length];
    private final TextView[] rowChoices = new TextView[4];
    private final TextView[] dockChoices = new TextView[DOCK_OPACITIES.length];
    private final TextView[] clockChoices = new TextView[CLOCK_FORMATS.length];

    private TextView wallpaperChoice;
    private TextView videoWallpaperChoice;
    private TextView wallpaperModeChoice;
    private TextView animationsChoice;
    private TextView advancedChoice;
    private TextView followThemeChoice;
    private TextView openOnStartChoice;

    private int columns;
    private int rowsBelowDock;
    private int dockOpacity;
    private String clockFormat;
    private boolean videoWallpaper;
    private String wallpaperMode;
    private boolean animations;
    private boolean advancedEffects;

    private LauncherSettingsPanel(Activity activity, View root, boolean floating, Host host) {
        this.activity = activity;
        this.root = root;
        this.floating = floating;
        this.host = host;
        this.choices = activity.getSharedPreferences(Config.SETTINGS_NAME, Activity.MODE_PRIVATE);
        bind();
    }

    static Dialog showDrawer(Activity activity, Host host) {
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        View view = LayoutInflater.from(activity).inflate(R.layout.activity_launcher_settings, null, false);
        view.setBackgroundResource(R.drawable.settings_drawer_bg);
        dialog.setContentView(view);
        new LauncherSettingsPanel(activity, view, true, new Host() {
            @Override
            public void onSettingChanged(ChangeType type) {
                host.onSettingChanged(type);
            }

            @Override
            public void onReorder() {
                dialog.dismiss();
                host.onReorder();
            }

            @Override
            public void onClosed() {
                dialog.dismiss();
            }
        });
        dialog.setOnDismissListener(d -> host.onClosed());
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = window.getAttributes();
            float density = activity.getResources().getDisplayMetrics().density;
            int screenW = activity.getResources().getDisplayMetrics().widthPixels;
            int screenH = activity.getResources().getDisplayMetrics().heightPixels;
            int margin = Math.round(18 * density);
            lp.width = Math.min(Math.round(440 * density), Math.round(screenW * 0.45f));
            lp.height = screenH - margin * 2;
            lp.gravity = Gravity.END | Gravity.TOP;
            lp.x = margin;
            lp.y = margin;
            lp.dimAmount = 0.08f;
            window.setAttributes(lp);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dialog.show();
        return dialog;
    }

    static LauncherSettingsPanel attach(Activity activity, Host host) {
        activity.setContentView(R.layout.activity_launcher_settings);
        View content = activity.findViewById(android.R.id.content);
        if (content instanceof View) {
            View root = ((android.view.ViewGroup) content).getChildAt(0);
            root.setBackgroundColor(0xFF101419);
            return new LauncherSettingsPanel(activity, root, false, host);
        }
        return null;
    }

    private void bind() {
        Config config = Config.load(activity);
        View reorderChoice = root.findViewById(R.id.reorderChoice);
        reorderChoice.setVisibility(config.launcherSettingsButton ? View.VISIBLE : View.GONE);
        reorderChoice.setOnClickListener(v -> host.onReorder());

        columns = config.columns;
        videoWallpaper = config.videoWallpaper;
        wallpaperMode = "single".equals(choices.getString("wallpaper_mode", "rotate")) ? "single" : "rotate";
        rowsBelowDock = config.rowsBelowDock;
        dockOpacity = config.dockOpacity;
        clockFormat = config.clockFormat;
        animations = config.animations;
        advancedEffects = config.animations && config.advancedEffects;

        int[] ids = {R.id.columns4, R.id.columns5, R.id.columns6, R.id.columns7,
                R.id.columns8, R.id.columns10, R.id.columns12};
        for (int i = 0; i < ids.length; i++) {
            final int value = COLUMN_VALUES[i];
            columnChoices[i] = root.findViewById(ids[i]);
            columnChoices[i].setOnClickListener(v -> {
                if (columns == value) return;
                columns = value;
                choices.edit().putInt("columns", value).apply();
                changed(ChangeType.LAYOUT);
                refresh();
            });
        }

        int[] rowIds = {R.id.rows0, R.id.rows1, R.id.rows2, R.id.rows3};
        for (int i = 0; i < rowIds.length; i++) {
            final int value = i;
            rowChoices[i] = root.findViewById(rowIds[i]);
            rowChoices[i].setOnClickListener(v -> {
                if (rowsBelowDock == value) return;
                rowsBelowDock = value;
                choices.edit().putInt(Config.ROWS_BELOW_DOCK_KEY, value).apply();
                changed(ChangeType.LAYOUT);
                refresh();
            });
        }

        int[] dockIds = {R.id.dock100, R.id.dock70, R.id.dock50, R.id.dock30, R.id.dock0};
        for (int i = 0; i < dockIds.length; i++) {
            final int value = DOCK_OPACITIES[i];
            dockChoices[i] = root.findViewById(dockIds[i]);
            dockChoices[i].setOnClickListener(v -> {
                if (dockOpacity == value) return;
                dockOpacity = value;
                choices.edit().putInt(Config.DOCK_OPACITY_KEY, value).apply();
                changed(ChangeType.DOCK_OPACITY);
                refresh();
            });
        }

        int[] clockIds = {R.id.clockSystem, R.id.clock12, R.id.clock24};
        for (int i = 0; i < clockIds.length; i++) {
            final String value = CLOCK_FORMATS[i];
            clockChoices[i] = root.findViewById(clockIds[i]);
            clockChoices[i].setOnClickListener(v -> {
                if (value.equals(clockFormat)) return;
                clockFormat = value;
                choices.edit().putString(Config.CLOCK_FORMAT_KEY, value).apply();
                changed(ChangeType.CLOCK);
                refresh();
            });
        }

        if (activity.getResources().getBoolean(R.bool.rtl_menu_bar)) {
            root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        }
        if (activity.getResources().getBoolean(R.bool.rtl_app_grid)) {
            reverseRow(columnChoices);
            reverseRow(rowChoices);
            reverseRow(dockChoices);
            reverseRow(clockChoices);
        }

        wallpaperChoice = root.findViewById(R.id.wallpaperChoice);
        wallpaperChoice.setOnClickListener(v -> openPicker(WallpaperPickerActivity.KIND_STILLS));

        wallpaperModeChoice = root.findViewById(R.id.wallpaperModeChoice);
        wallpaperModeChoice.setOnClickListener(v -> {
            wallpaperMode = "single".equals(wallpaperMode) ? "rotate" : "single";
            choices.edit().putString("wallpaper_mode", wallpaperMode).apply();
            changed(ChangeType.WALLPAPER);
            refresh();
        });

        root.findViewById(R.id.chooseWallpaperChoice).setOnClickListener(v -> openPicker(WallpaperPickerActivity.KIND_STILLS));
        root.findViewById(R.id.chooseVideoChoice).setOnClickListener(v -> openPicker(WallpaperPickerActivity.KIND_VIDEOS));

        videoWallpaperChoice = root.findViewById(R.id.videoWallpaperChoice);
        videoWallpaperChoice.setOnClickListener(v -> {
            videoWallpaper = !videoWallpaper;
            choices.edit().putBoolean(VIDEO_WALLPAPER_KEY, videoWallpaper).apply();
            changed(ChangeType.WALLPAPER);
            refresh();
        });

        animationsChoice = root.findViewById(R.id.animationsChoice);
        animationsChoice.setOnClickListener(v -> {
            animations = !animations;
            if (!animations) advancedEffects = false;
            choices.edit().putBoolean("animations", animations)
                    .putBoolean("advanced_effects", advancedEffects).apply();
            changed(ChangeType.ALL);
            refresh();
        });

        advancedChoice = root.findViewById(R.id.advancedChoice);
        advancedChoice.setOnClickListener(v -> {
            if (advancedEffects) {
                setAdvanced(false);
            } else {
                new AlertDialog.Builder(activity)
                        .setTitle(R.string.advanced_effects)
                        .setMessage(R.string.advanced_effects_warning)
                        .setPositiveButton(R.string.enable, (dialog, which) -> setAdvanced(true))
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
            }
        });

        openOnStartChoice = root.findViewById(R.id.openOnStartChoice);
        if (config.openOnStartChoice) {
            openOnStartChoice.setVisibility(View.VISIBLE);
            openOnStartChoice.setOnClickListener(v -> showOpenOnStartPicker());
        }

        followThemeChoice = root.findViewById(R.id.followThemeChoice);
        followThemeChoice.setOnClickListener(v -> {
            if (!hasOnTvChoices()) return;
            choices.edit().remove("columns").remove(Config.ROWS_BELOW_DOCK_KEY).remove("animations")
                    .remove("advanced_effects").remove(Config.WALLPAPER_CHOICE_KEY).remove(VIDEO_WALLPAPER_KEY)
                    .remove("wallpaper_mode").remove("video_choice")
                    .remove(Config.DOCK_OPACITY_KEY).remove(Config.CLOCK_FORMAT_KEY).remove(OpenOnStart.KEY).commit();
            Config current = Config.load(activity);
            columns = current.columns;
            videoWallpaper = current.videoWallpaper;
            wallpaperMode = current.singleWallpaper ? "single" : "rotate";
            rowsBelowDock = current.rowsBelowDock;
            dockOpacity = current.dockOpacity;
            clockFormat = current.clockFormat;
            animations = current.animations;
            advancedEffects = current.animations && current.advancedEffects;
            changed(ChangeType.ALL);
            refresh();
        });

        root.findViewById(R.id.defaultHomeChoice).setOnClickListener(v ->
                open(new Intent(activity, HomeSettingsActivity.class)));
        root.findViewById(R.id.tvSettingsChoice).setOnClickListener(v ->
                open(SystemSettings.intent(activity, Settings.ACTION_SETTINGS)));

        refresh();
        if (config.launcherSettingsButton) reorderChoice.requestFocus();
        else columnChoices[columnIndex(columns)].requestFocus();
    }

    static int columnIndex(int value) {
        for (int i = 0; i < COLUMN_VALUES.length; i++) {
            if (COLUMN_VALUES[i] == value) return i;
        }
        return 0;
    }

    private void reverseRow(TextView[] views) {
        LinearLayout row = (LinearLayout) views[0].getParent();
        row.removeAllViews();
        for (int i = views.length - 1; i >= 0; i--) row.addView(views[i]);
    }

    private void openPicker(String kind) {
        if (floating) {
            WallpaperPickerPanel.showDialog(activity, kind, () -> {
                Config latest = Config.load(activity);
                videoWallpaper = latest.videoWallpaper;
                wallpaperMode = latest.singleWallpaper ? "single" : "rotate";
                refresh();
                host.onSettingChanged(ChangeType.WALLPAPER);
            });
        } else {
            activity.startActivity(new Intent(activity, WallpaperPickerActivity.class)
                    .putExtra(WallpaperPickerActivity.EXTRA_KIND, kind));
        }
    }

    private void showOpenOnStartPicker() {
        PackageManager pm = activity.getPackageManager();
        List<String[]> apps = new ArrayList<>();
        Intent tv = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        for (ResolveInfo r : pm.queryIntentActivities(tv, 0)) {
            String pkg = r.activityInfo.packageName;
            if (pkg.equals(activity.getPackageName())) continue;
            boolean seen = false;
            for (String[] a : apps) seen |= a[1].equals(pkg);
            if (!seen) apps.add(new String[]{r.loadLabel(pm).toString(), pkg});
        }
        Collections.sort(apps, (a, b) -> a[0].compareToIgnoreCase(b[0]));
        String[] labels = new String[apps.size() + 1];
        labels[0] = activity.getString(R.string.off);
        String current = choices.getString(OpenOnStart.KEY, "");
        int checked = 0;
        for (int i = 0; i < apps.size(); i++) {
            labels[i + 1] = apps.get(i)[0];
            if (apps.get(i)[1].equals(current)) checked = i + 1;
        }
        new AlertDialog.Builder(activity)
                .setTitle(R.string.open_on_start_label)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    if (which == 0) choices.edit().remove(OpenOnStart.KEY).apply();
                    else {
                        OpenOnStart.skipThisBoot(activity);
                        choices.edit().putString(OpenOnStart.KEY, apps.get(which - 1)[1]).apply();
                    }
                    refresh();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private String openOnStartLabel() {
        String pkg = choices.getString(OpenOnStart.KEY, "");
        if (pkg.isEmpty()) return activity.getString(R.string.off);
        try {
            PackageManager pm = activity.getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private void changed(ChangeType type) {
        choices.edit().putLong(Config.SETTINGS_REVISION_KEY,
                choices.getLong(Config.SETTINGS_REVISION_KEY, 0) + 1).apply();
        host.onSettingChanged(type);
    }

    private void setAdvanced(boolean enabled) {
        advancedEffects = enabled;
        choices.edit().putBoolean("advanced_effects", enabled).apply();
        changed(ChangeType.LAYOUT);
        refresh();
    }

    private void refresh() {
        for (int i = 0; i < columnChoices.length; i++) {
            columnChoices[i].setSelected(columns == COLUMN_VALUES[i]);
        }
        for (int i = 0; i < rowChoices.length; i++) {
            rowChoices[i].setSelected(rowsBelowDock == i);
        }
        for (int i = 0; i < dockChoices.length; i++) {
            dockChoices[i].setSelected(dockOpacity == DOCK_OPACITIES[i]);
        }
        for (int i = 0; i < clockChoices.length; i++) {
            clockChoices[i].setSelected(CLOCK_FORMATS[i].equals(clockFormat));
        }
        wallpaperModeChoice.setText(activity.getString(R.string.wallpaper_mode_state,
                activity.getString("single".equals(wallpaperMode)
                        ? R.string.wallpaper_mode_single : R.string.wallpaper_mode_rotate)));
        ((TextView) root.findViewById(R.id.chooseWallpaperChoice)).setText(R.string.choose_wallpaper);
        ((TextView) root.findViewById(R.id.chooseVideoChoice)).setText(R.string.choose_video);
        videoWallpaperChoice.setText(activity.getString(R.string.video_wallpaper_state,
                activity.getString(videoWallpaper ? R.string.on : R.string.off)));
        animationsChoice.setText(activity.getString(R.string.animations_state,
                activity.getString(animations ? R.string.on : R.string.off)));
        advancedChoice.setText(activity.getString(R.string.advanced_effects_state,
                activity.getString(advancedEffects ? R.string.on : R.string.off)));
        advancedChoice.setEnabled(animations);
        advancedChoice.setAlpha(animations ? 1f : 0.5f);
        String wallpaperCurrent = choices.getString(Config.WALLPAPER_CHOICE_KEY, null);
        wallpaperChoice.setText(activity.getString(R.string.wallpaper_state,
                "none".equals(wallpaperCurrent) ? activity.getString(R.string.wallpaper_none)
                        : wallpaperCurrent != null ? wallpaperCurrent
                        : activity.getString(R.string.wallpaper_theme_default)));
        openOnStartChoice.setText(activity.getString(R.string.open_on_start_state, openOnStartLabel()));
        followThemeChoice.setSelected(!hasOnTvChoices());
    }

    private boolean hasOnTvChoices() {
        return choices.contains("columns") || choices.contains(Config.ROWS_BELOW_DOCK_KEY)
                || choices.contains("animations") || choices.contains("advanced_effects")
                || choices.contains(Config.WALLPAPER_CHOICE_KEY) || choices.contains(VIDEO_WALLPAPER_KEY)
                || choices.contains("wallpaper_mode") || choices.contains("video_choice")
                || choices.contains(Config.DOCK_OPACITY_KEY)
                || choices.contains(Config.CLOCK_FORMAT_KEY) || choices.contains(OpenOnStart.KEY);
    }

    private void open(Intent intent) {
        try {
            activity.startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(activity, R.string.not_available, Toast.LENGTH_LONG).show();
        }
    }
}
