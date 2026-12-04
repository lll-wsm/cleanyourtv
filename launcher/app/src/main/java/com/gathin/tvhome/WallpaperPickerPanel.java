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
import android.widget.TextView;

import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Thumbnail grid for picking a still wallpaper or video clip. Hosted either inside a floating Dialog over Home
 * (keeping the background video running) or inside WallpaperPickerActivity.
 */
final class WallpaperPickerPanel {
    private final Context context;
    private final ExecutorService decoder = Executors.newFixedThreadPool(3);
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LruCache<String, Bitmap> thumbs = new LruCache<>(48);
    private final Runnable onPicked;

    private WallpaperPickerPanel(Context context, Runnable onPicked) {
        this.context = context;
        this.onPicked = onPicked;
    }

    static Dialog showDialog(Activity activity, String kind, Runnable onPicked) {
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        WallpaperPickerPanel panel = new WallpaperPickerPanel(activity, () -> {
            dialog.dismiss();
            if (onPicked != null) onPicked.run();
        });
        FrameLayout content = panel.buildView(kind, true);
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

    static WallpaperPickerPanel attach(Activity activity, String kind, Runnable onPicked) {
        WallpaperPickerPanel panel = new WallpaperPickerPanel(activity, onPicked);
        activity.setContentView(panel.buildView(kind, false));
        return panel;
    }

    void destroy() {
        decoder.shutdownNow();
        thumbs.evictAll();
    }

    private FrameLayout buildView(String kind, boolean floating) {
        boolean videos = WallpaperPickerActivity.KIND_VIDEOS.equals(kind);
        List<File> files = videos ? VideoWallpaperPlayer.videos(context) : WallpaperRotation.images(
                new File(context.getExternalFilesDir(null), "wallpapers"));

        FrameLayout root = new FrameLayout(context);
        if (floating) {
            root.setBackgroundResource(R.drawable.settings_drawer_bg);
        } else {
            root.setBackgroundColor(0xFF0B0B0D);
        }

        TextView title = new TextView(context);
        title.setText(videos ? R.string.pick_video : R.string.pick_wallpaper);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(floating ? 22 : 26);
        title.setPadding(dp(32), dp(22), dp(32), dp(8));
        root.addView(title, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        RecyclerView grid = new RecyclerView(context);
        grid.setLayoutManager(new GridLayoutManager(context, floating ? 4 : 5));
        grid.setPadding(dp(24), dp(68), dp(24), dp(24));
        grid.setClipToPadding(false);
        String current = context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE)
                .getString(videos ? "video_choice" : Config.WALLPAPER_CHOICE_KEY, null);
        grid.setAdapter(new Adapter(files, videos, current));
        root.addView(grid, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        if (files.isEmpty()) {
            TextView empty = new TextView(context);
            empty.setText(R.string.pick_empty);
            empty.setTextColor(0xFFAAAAAA);
            empty.setTextSize(18);
            empty.setGravity(Gravity.CENTER);
            root.addView(empty, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        return root;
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

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private void pick(File file, boolean videos) {
        SharedPreferences prefs = context.getSharedPreferences(Config.SETTINGS_NAME, Context.MODE_PRIVATE);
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
        if (onPicked != null) onPicked.run();
    }

    private final class Adapter extends RecyclerView.Adapter<Holder> {
        private final List<File> files;
        private final boolean videos;
        private final String current;

        Adapter(List<File> files, boolean videos, String current) {
            this.files = new ArrayList<>(files);
            this.videos = videos;
            this.current = current;
        }

        @Override
        public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
            FrameLayout cell = new FrameLayout(context);
            cell.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150)));
            cell.setPadding(dp(8), dp(8), dp(8), dp(8));
            cell.setFocusable(true);
            cell.setClickable(true);
            cell.setBackground(cellBackground(false, false));

            ImageView image = new ImageView(context);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setContentDescription(null);
            cell.addView(image, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

            TextView name = new TextView(context);
            name.setTextColor(0xFFFFFFFF);
            name.setTextSize(11);
            name.setSingleLine(true);
            name.setGravity(Gravity.CENTER);
            name.setBackgroundColor(0x99000000);
            cell.addView(name, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
            Holder holder = new Holder(cell, image, name);
            cell.setOnFocusChangeListener((v, focused) ->
                    v.setBackground(cellBackground(holder.current, focused)));
            return holder;
        }

        @Override
        public void onBindViewHolder(Holder holder, int position) {
            File file = files.get(position);
            String label = file.getName().replaceFirst("\\.[^.]+$", "");
            holder.current = file.getName().equals(current);
            holder.name.setText(holder.current ? "✓ " + label : label);
            holder.itemView.setBackground(cellBackground(holder.current, holder.itemView.isFocused()));
            holder.image.setImageBitmap(null);
            Bitmap cached = thumbs.get(file.getAbsolutePath());
            if (cached == null) cached = ThumbCache.load(context, file);
            if (cached != null) {
                holder.image.setTag(null);
                holder.image.setImageBitmap(cached);
            } else {
                holder.image.setTag(file.getAbsolutePath());
                decoder.execute(() -> {
                    Bitmap bitmap = ThumbCache.make(context, file, videos);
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
            holder.itemView.setOnClickListener(v -> pick(file, videos));
        }

        @Override
        public int getItemCount() {
            return files.size();
        }
    }

    private static final class Holder extends RecyclerView.ViewHolder {
        final ImageView image;
        final TextView name;
        boolean current;

        Holder(View item, ImageView image, TextView name) {
            super(item);
            this.image = image;
            this.name = name;
        }
    }
}
