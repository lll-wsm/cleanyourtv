package com.gathin.tvhome;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Thumbnail grid for picking a still wallpaper or video clip, managing the static-wallpaper rotation pool,
 * and importing custom files from system storage.
 */
final class WallpaperPickerPanel {
    interface Listener {
        void onChanged(boolean closePicker);
    }

    private final Activity activity;
    private final ExecutorService decoder = Executors.newFixedThreadPool(3);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> thumbs = new LruCache<>(48);
    private final Listener listener;

    private boolean videos;
    private boolean poolEditing;
    /** True once the pool pref exists: false means "all pictures rotate" rather than an empty selection. */
    private boolean poolExplicit;
    private boolean poolDirty;
    private final Set<String> pool = new HashSet<>();
    private final List<File> files = new ArrayList<>();
    private Adapter adapter;
    private TextView btnPool;
    private LinearLayout poolSubBar;
    private TextView hintLabel;
    private TextView emptyView;

    private WallpaperPickerPanel(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
    }

    static Dialog showDialog(Activity activity, String kind, Listener listener) {
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        WallpaperPickerPanel panel = new WallpaperPickerPanel(activity, closePicker -> {
            if (closePicker) dialog.dismiss();
            if (listener != null) listener.onChanged(closePicker);
        });
        View content = panel.buildView(kind, true);
        dialog.setContentView(content);
        dialog.setOnDismissListener(d -> panel.destroy());
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.width = Math.round(activity.getResources().getDisplayMetrics().widthPixels * 0.86f);
            lp.height = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.84f);
            lp.gravity = Gravity.CENTER;
            lp.dimAmount = 0.25f;
            window.setAttributes(lp);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dialog.show();
        return dialog;
    }

    static WallpaperPickerPanel attach(Activity activity, String kind, Runnable onDone) {
        WallpaperPickerPanel panel = new WallpaperPickerPanel(activity, closePicker -> {
            if (closePicker && onDone != null) onDone.run();
        });
        activity.setContentView(panel.buildView(kind, false));
        return panel;
    }

    void destroy() {
        if (poolDirty) {
            poolDirty = false;
            if (listener != null) listener.onChanged(false);
        }
        decoder.shutdownNow();
        thumbs.evictAll();
    }

    private View buildView(String kind, boolean floating) {
        videos = WallpaperPickerActivity.KIND_VIDEOS.equals(kind);
        SharedPreferences prefs = activity.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
        Set<String> savedPool = prefs.getStringSet(WallpaperRotation.POOL_KEY, null);
        if (savedPool != null) {
            pool.addAll(savedPool);
            poolExplicit = true;
        }
        reloadFileList();

        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        if (floating) {
            container.setBackgroundResource(R.drawable.settings_drawer_bg);
        } else {
            container.setBackgroundColor(0xFF0B0B0D);
        }

        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(28), dp(20), dp(28), dp(10));

        TextView title = new TextView(activity);
        title.setText(videos ? R.string.pick_video : R.string.pick_wallpaper);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(floating ? 21 : 24);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnImport = makePill(activity.getString(R.string.import_media), false);
        btnImport.setOnClickListener(v -> MediaImporter.start(activity, videos, added -> {
            if (added.isEmpty()) return;
            if (!videos && poolExplicit) {
                for (File f : added) pool.add(f.getName());
                savePool();
            }
            reloadFileList();
            if (adapter != null) adapter.notifyDataSetChanged();
            updatePoolUi();
            if (listener != null) listener.onChanged(false);
        }));
        header.addView(btnImport);

        if (!videos) {
            btnPool = makePill("", false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(dp(10));
            btnPool.setOnClickListener(v -> togglePoolEditing());
            header.addView(btnPool, lp);
        }
        container.addView(header);

        if (!videos) {
            poolSubBar = new LinearLayout(activity);
            poolSubBar.setOrientation(LinearLayout.HORIZONTAL);
            poolSubBar.setGravity(Gravity.CENTER_VERTICAL);
            poolSubBar.setPadding(dp(28), dp(4), dp(28), dp(8));

            hintLabel = new TextView(activity);
            hintLabel.setTextColor(0xB8FFFFFF);
            hintLabel.setTextSize(13);
            poolSubBar.addView(hintLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView btnAll = makePill(activity.getString(R.string.pool_select_all), false);
            btnAll.setOnClickListener(v -> {
                poolExplicit = true;
                pool.clear();
                for (File f : files) pool.add(f.getName());
                savePool();
            });
            TextView btnClear = makePill(activity.getString(R.string.pool_clear), false);
            LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clearLp.setMarginStart(dp(8));
            btnClear.setOnClickListener(v -> {
                poolExplicit = true;
                pool.clear();
                savePool();
            });
            TextView btnDone = makePill(activity.getString(R.string.pool_done), true);
            LinearLayout.LayoutParams doneLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            doneLp.setMarginStart(dp(8));
            btnDone.setOnClickListener(v -> togglePoolEditing());

            poolSubBar.addView(btnAll);
            poolSubBar.addView(btnClear, clearLp);
            poolSubBar.addView(btnDone, doneLp);
            container.addView(poolSubBar);
        }

        FrameLayout contentWrap = new FrameLayout(activity);
        RecyclerView grid = new RecyclerView(activity);
        grid.setLayoutManager(new GridLayoutManager(activity, floating ? 4 : 5));
        grid.setPadding(dp(24), dp(8), dp(24), dp(24));
        grid.setClipToPadding(false);
        String current = prefs.getString(videos ? "video_choice" : Config.WALLPAPER_CHOICE_KEY, null);
        adapter = new Adapter(current);
        grid.setAdapter(adapter);
        contentWrap.addView(grid, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        emptyView = new TextView(activity);
        emptyView.setText(R.string.pick_empty);
        emptyView.setTextColor(0xFFAAAAAA);
        emptyView.setTextSize(18);
        emptyView.setGravity(Gravity.CENTER);
        contentWrap.addView(emptyView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        container.addView(contentWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        updatePoolUi();
        return container;
    }

    private void reloadFileList() {
        files.clear();
        files.addAll(videos ? VideoWallpaperPlayer.videos(activity)
                : WallpaperRotation.images(new File(activity.getExternalFilesDir(null), "wallpapers")));
    }

    private void togglePoolEditing() {
        poolEditing = !poolEditing;
        updatePoolUi();
        if (adapter != null) adapter.notifyDataSetChanged();
        if (!poolEditing && poolDirty) {
            poolDirty = false;
            if (listener != null) listener.onChanged(false);
        }
    }

    /** Saves edits without reloading Home; the reload waits for Done or for the picker to close. */
    private void savePool() {
        poolExplicit = true;
        poolDirty = true;
        SharedPreferences prefs = activity.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
        prefs.edit()
                .putStringSet(WallpaperRotation.POOL_KEY, new HashSet<>(pool))
                .putLong(Config.SETTINGS_REVISION_KEY, prefs.getLong(Config.SETTINGS_REVISION_KEY, 0) + 1)
                .apply();
        updatePoolUi();
        if (adapter != null) adapter.notifyDataSetChanged();
    }

    private void updatePoolUi() {
        if (emptyView != null) {
            emptyView.setVisibility(files.isEmpty() ? View.VISIBLE : View.GONE);
        }
        if (videos || btnPool == null) return;
        int count = poolExplicit ? pool.size() : files.size();
        btnPool.setText(activity.getString(poolEditing ? R.string.pool_editing : R.string.pool_manage, count));
        hintLabel.setText(poolEditing
                ? activity.getString(R.string.pool_hint_edit, count)
                : activity.getString(R.string.pool_hint_browse));
        int vis = poolEditing ? View.VISIBLE : View.GONE;
        for (int i = 1; i < poolSubBar.getChildCount(); i++) {
            poolSubBar.getChildAt(i).setVisibility(vis);
        }
    }

    private TextView makePill(String text, boolean accent) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextColor(accent ? 0xFFBBF7D0 : 0xFFFFFFFF);
        tv.setTextSize(13);
        tv.setFocusable(true);
        tv.setClickable(true);
        tv.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(accent ? 0x384ADE80 : 0x1AFFFFFF);
        bg.setCornerRadius(dp(999));
        bg.setStroke(dp(1), accent ? 0xA64ADE80 : 0x29FFFFFF);
        tv.setBackground(bg);
        tv.setOnFocusChangeListener((v, focused) -> {
            bg.setStroke(dp(2), focused ? 0xFFFFFFFF : (accent ? 0xA64ADE80 : 0x29FFFFFF));
            bg.setColor(focused ? 0x33FFFFFF : (accent ? 0x384ADE80 : 0x1AFFFFFF));
        });
        return tv;
    }

    private GradientDrawable cellBackground(boolean current, boolean focused) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xFF16161A);
        if (current) {
            background.setStroke(dp(focused ? 4 : 3), 0xFFFFB300);
        } else if (focused) {
            background.setStroke(dp(3), 0xFFFFFFFF);
        }
        background.setCornerRadius(dp(8));
        return background;
    }

    private GradientDrawable badgeBackground(boolean inPool) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(inPool ? 0xFF22C55E : 0x73000000);
        bg.setStroke(dp(2), inPool ? 0xFFBBF7D0 : 0xBFFFFFFF);
        return bg;
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private void pick(File file) {
        SharedPreferences prefs = activity.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
        SharedPreferences.Editor edit = prefs.edit();
        if (videos) {
            edit.putString("video_choice", file.getName());
        } else {
            edit.putString(Config.WALLPAPER_CHOICE_KEY, file.getName());
        }
        edit.putBoolean("video_wallpaper", videos);
        edit.putString("wallpaper_mode", "single");
        edit.putLong(Config.SETTINGS_REVISION_KEY, prefs.getLong(Config.SETTINGS_REVISION_KEY, 0) + 1);
        edit.apply();
        if (listener != null) listener.onChanged(true);
    }

    private final class Adapter extends RecyclerView.Adapter<Holder> {
        private final String current;

        Adapter(String current) {
            this.current = current;
        }

        @Override
        public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
            FrameLayout cell = new FrameLayout(activity);
            cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150)));
            cell.setPadding(dp(8), dp(8), dp(8), dp(8));
            cell.setFocusable(true);
            cell.setClickable(true);
            cell.setBackground(cellBackground(false, false));

            ImageView image = new ImageView(activity);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setContentDescription(null);
            cell.addView(image, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            TextView badge = new TextView(activity);
            badge.setGravity(Gravity.CENTER);
            badge.setTextSize(12);
            badge.setTextColor(0xFF052E16);
            FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP | Gravity.END);
            badgeLp.topMargin = dp(6);
            badgeLp.rightMargin = dp(6);
            cell.addView(badge, badgeLp);

            TextView name = new TextView(activity);
            name.setTextColor(0xFFFFFFFF);
            name.setTextSize(11);
            name.setSingleLine(true);
            name.setGravity(Gravity.CENTER);
            name.setBackgroundColor(0x99000000);
            cell.addView(name, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

            Holder holder = new Holder(cell, image, name, badge);
            cell.setOnFocusChangeListener((v, focused) ->
                    v.setBackground(cellBackground(holder.current, focused)));
            return holder;
        }

        @Override
        public void onBindViewHolder(Holder holder, int position) {
            File file = files.get(position);
            String label = file.getName().replaceFirst("\\.[^.]+$", "");
            holder.current = !poolEditing && file.getName().equals(current);
            boolean inPool = !videos && (!poolExplicit || pool.contains(file.getName()));
            holder.name.setText(holder.current ? "✓ " + label : label);
            holder.itemView.setBackground(cellBackground(holder.current, holder.itemView.isFocused()));
            holder.image.setAlpha(poolEditing && !inPool ? 0.52f : 1f);

            if (videos) {
                holder.badge.setVisibility(View.GONE);
            } else {
                holder.badge.setVisibility(inPool || poolEditing ? View.VISIBLE : View.GONE);
                holder.badge.setText(inPool ? "✓" : "");
                holder.badge.setBackground(badgeBackground(inPool));
            }

            holder.image.setImageBitmap(null);
            Bitmap cached = thumbs.get(file.getAbsolutePath());
            if (cached == null) cached = ThumbCache.load(activity, file);
            if (cached != null) {
                holder.image.setTag(null);
                holder.image.setImageBitmap(cached);
            } else {
                holder.image.setTag(file.getAbsolutePath());
                decoder.execute(() -> {
                    Bitmap bitmap = ThumbCache.make(activity, file, videos);
                    if (bitmap == null) return;
                    thumbs.put(file.getAbsolutePath(), bitmap);
                    main.post(() -> {
                        if (file.getAbsolutePath().equals(holder.image.getTag())) {
                            holder.image.setImageBitmap(bitmap);
                        }
                    });
                });
            }
            if (cached == null && holder.image.getDrawable() == null) {
                holder.image.setBackgroundColor(0xFF232329);
            } else {
                holder.image.setBackground(null);
            }
            holder.itemView.setOnClickListener(v -> {
                if (!videos && poolEditing) {
                    if (!poolExplicit) {
                        // The rotation started with every picture in it; editing makes that selection explicit.
                        poolExplicit = true;
                        for (File f : files) pool.add(f.getName());
                    }
                    if (pool.contains(file.getName())) pool.remove(file.getName());
                    else pool.add(file.getName());
                    savePool();
                } else {
                    pick(file);
                }
            });
        }

        @Override
        public int getItemCount() {
            return files.size();
        }
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        final ImageView image;
        final TextView name;
        final TextView badge;
        boolean current;

        Holder(View item, ImageView image, TextView name, TextView badge) {
            super(item);
            this.image = image;
            this.name = name;
            this.badge = badge;
        }
    }
}
