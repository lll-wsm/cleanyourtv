package com.gathin.tvhome;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Multi-select importer for custom wallpapers (images) and video wallpapers (.mp4).
 * Uses the system document picker (ACTION_OPEN_DOCUMENT + EXTRA_ALLOW_MULTIPLE) when available, and falls back
 * to a remote-friendly local directory browser (including USB drives under /storage) on TV firmware without DocumentsUI.
 */
final class MediaImporter {
    static final int REQUEST_CODE_OPEN_DOCS = 4101;
    static final int REQUEST_CODE_STORAGE_PERM = 4102;

    interface Callback {
        void onImported(List<File> added);
    }

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> new Thread(r, "media-import"));
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static boolean pendingVideos;
    private static Callback pendingCallback;
    private static boolean pendingPermissionBrowser;

    private MediaImporter() {
    }

    /** Android TV's placeholder that claims OPEN_DOCUMENT when the firmware has no DocumentsUI. */
    private static final String TV_DOCUMENTS_STUB = "com.android.tv.frameworkpackagestubs";

    static void start(Activity activity, boolean videos, Callback callback) {
        pendingVideos = videos;
        pendingCallback = callback;

        Intent openDoc = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        openDoc.addCategory(Intent.CATEGORY_OPENABLE);
        openDoc.setType(videos ? "video/*" : "image/*");
        openDoc.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        // Android TV firmware without DocumentsUI answers OPEN_DOCUMENT with Stubs$DocumentsStub, which shows
        // nothing and returns cancelled; read the real handlers so that case falls back to the storage browser.
        List<ResolveInfo> handlers = activity.getPackageManager().queryIntentActivities(openDoc, 0);
        boolean realPicker = false;
        for (ResolveInfo handler : handlers) {
            String pkg = handler.activityInfo == null ? "" : handler.activityInfo.packageName;
            if (!TV_DOCUMENTS_STUB.equals(pkg)) {
                realPicker = true;
                break;
            }
        }
        if (realPicker) {
            try {
                activity.startActivityForResult(openDoc, REQUEST_CODE_OPEN_DOCS);
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) {
            }
        }
        openFallbackBrowser(activity, videos, callback);
    }

    static boolean handleActivityResult(Activity activity, int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_CODE_OPEN_DOCS) return false;
        Callback cb = pendingCallback;
        boolean videos = pendingVideos;
        pendingCallback = null;
        if (resultCode != Activity.RESULT_OK || data == null || cb == null) return true;

        List<Uri> uris = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) {
                Uri uri = clip.getItemAt(i).getUri();
                if (uri != null) uris.add(uri);
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        if (!uris.isEmpty()) {
            copyUris(activity, uris, videos, cb);
        }
        return true;
    }

    static boolean handlePermissionResult(Activity activity, int requestCode, int[] grantResults) {
        if (requestCode != REQUEST_CODE_STORAGE_PERM) return false;
        if (!pendingPermissionBrowser) return true;
        pendingPermissionBrowser = false;
        boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (granted) {
            showDirectoryBrowser(activity, pendingVideos, pendingCallback);
        } else {
            Toast.makeText(activity, R.string.import_permission_denied, Toast.LENGTH_LONG).show();
        }
        return true;
    }

    private static void openFallbackBrowser(Activity activity, boolean videos, Callback callback) {
        String perm = requiredPermission(videos);
        if (activity.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) {
            showDirectoryBrowser(activity, videos, callback);
        } else {
            pendingVideos = videos;
            pendingCallback = callback;
            pendingPermissionBrowser = true;
            activity.requestPermissions(new String[]{perm}, REQUEST_CODE_STORAGE_PERM);
        }
    }

    private static String requiredPermission(boolean videos) {
        if (Build.VERSION.SDK_INT >= 33) {
            return videos ? Manifest.permission.READ_MEDIA_VIDEO : Manifest.permission.READ_MEDIA_IMAGES;
        }
        return Manifest.permission.READ_EXTERNAL_STORAGE;
    }

    private static void showDirectoryBrowser(Activity activity, boolean videos, Callback callback) {
        List<File> roots = storageRoots();
        if (roots.isEmpty()) {
            Toast.makeText(activity, R.string.import_no_storage, Toast.LENGTH_SHORT).show();
            return;
        }
        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        float d = activity.getResources().getDisplayMetrics().density;
        LinearLayout container = new LinearLayout(activity);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackgroundResource(R.drawable.settings_drawer_bg);
        int pad = Math.round(22 * d);
        container.setPadding(pad, pad, pad, pad);

        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(activity);
        title.setText(videos ? R.string.import_videos : R.string.import_wallpapers);
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(20);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView btnImport = makePill(activity, activity.getString(R.string.import_confirm_count, 0), true);
        TextView btnCancel = makePill(activity, activity.getString(android.R.string.cancel), false);
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cancelLp.setMarginEnd(Math.round(10 * d));
        header.addView(btnCancel, cancelLp);
        header.addView(btnImport);
        container.addView(header);

        TextView pathLabel = new TextView(activity);
        pathLabel.setTextColor(0xFF93C5FD);
        pathLabel.setTextSize(13);
        pathLabel.setPadding(0, Math.round(10 * d), 0, Math.round(10 * d));
        container.addView(pathLabel);

        ScrollView scroll = new ScrollView(activity);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        container.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        Set<File> selected = new HashSet<>();
        File[] currentDir = {roots.size() == 1 ? roots.get(0) : null};

        Runnable[] render = new Runnable[1];
        render[0] = () -> {
            btnImport.setText(activity.getString(R.string.import_confirm_count, selected.size()));
            list.removeAllViews();
            File dir = currentDir[0];
            if (dir == null) {
                pathLabel.setText(R.string.import_select_storage);
                for (File root : roots) {
                    String label = root.equals(Environment.getExternalStorageDirectory())
                            ? activity.getString(R.string.import_internal_storage) : root.getName();
                    TextView row = makeRow(activity, "▸  " + label, false);
                    row.setOnClickListener(v -> {
                        currentDir[0] = root;
                        render[0].run();
                    });
                    list.addView(row);
                }
            } else {
                pathLabel.setText(dir.getAbsolutePath());
                TextView up = makeRow(activity, "←  ..", false);
                up.setOnClickListener(v -> {
                    File parent = dir.getParentFile();
                    boolean atRoot = roots.contains(dir);
                    currentDir[0] = atRoot ? (roots.size() > 1 ? null : dir) : parent;
                    render[0].run();
                });
                list.addView(up);

                File[] children = dir.listFiles();
                if (children != null) {
                    Arrays.sort(children, (a, b) -> {
                        if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                        return a.getName().compareToIgnoreCase(b.getName());
                    });
                    for (File child : children) {
                        if (child.getName().startsWith(".")) continue;
                        if (child.isDirectory()) {
                            TextView row = makeRow(activity, "▸  " + child.getName(), false);
                            row.setOnClickListener(v -> {
                                currentDir[0] = child;
                                render[0].run();
                            });
                            list.addView(row);
                        } else if (matchesMedia(child, videos)) {
                            boolean checked = selected.contains(child);
                            TextView row = makeRow(activity, (checked ? "[x]  " : "[ ]  ") + child.getName(), checked);
                            row.setOnClickListener(v -> {
                                if (selected.contains(child)) selected.remove(child);
                                else selected.add(child);
                                render[0].run();
                            });
                            list.addView(row);
                        }
                    }
                }
            }
            list.post(() -> {
                if (list.getChildCount() > 0) list.getChildAt(0).requestFocus();
            });
        };

        btnCancel.setOnClickListener(v -> dialog.dismiss());
        btnImport.setOnClickListener(v -> {
            if (selected.isEmpty()) {
                Toast.makeText(activity, R.string.import_pick_first, Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            copyFiles(activity, new ArrayList<>(selected), videos, callback);
        });

        dialog.setContentView(container);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.width = Math.round(activity.getResources().getDisplayMetrics().widthPixels * 0.72f);
            lp.height = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.78f);
            lp.gravity = Gravity.CENTER;
            lp.dimAmount = 0.25f;
            window.setAttributes(lp);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        dialog.show();
        render[0].run();
    }

    private static List<File> storageRoots() {
        List<File> roots = new ArrayList<>();
        File primary = Environment.getExternalStorageDirectory();
        if (primary != null && primary.isDirectory() && primary.canRead()) {
            roots.add(primary);
        }
        File storage = new File("/storage");
        File[] volumes = storage.listFiles();
        if (volumes != null) {
            for (File v : volumes) {
                String name = v.getName();
                if ("emulated".equals(name) || "self".equals(name)) continue;
                if (v.isDirectory() && v.canRead() && !roots.contains(v)) roots.add(v);
            }
        }
        return roots;
    }

    static boolean matchesMedia(File file, boolean videos) {
        if (file == null || !file.isFile() || file.length() <= 0) return false;
        String name = file.getName().toLowerCase(Locale.ROOT);
        if (videos) return name.endsWith(".mp4");
        return file.length() <= 10 * 1024 * 1024 && (name.endsWith(".jpg") || name.endsWith(".jpeg")
                || name.endsWith(".png") || name.endsWith(".webp"));
    }

    private static void copyUris(Activity activity, List<Uri> uris, boolean videos, Callback callback) {
        Context app = activity.getApplicationContext();
        Toast.makeText(activity, activity.getString(R.string.import_progress, uris.size()), Toast.LENGTH_SHORT).show();
        WORKER.execute(() -> {
            List<File> added = new ArrayList<>();
            int skipped = 0;
            File targetDir = targetDirectory(app, videos);
            ContentResolver cr = app.getContentResolver();
            for (Uri uri : uris) {
                String name = queryName(cr, uri, videos);
                File dest = uniqueFile(targetDir, name);
                try (InputStream in = cr.openInputStream(uri)) {
                    if (in == null) {
                        skipped++;
                        continue;
                    }
                    try (FileOutputStream out = new FileOutputStream(dest)) {
                        byte[] buf = new byte[65536];
                        int read;
                        while ((read = in.read(buf)) > 0) out.write(buf, 0, read);
                    }
                    if (dest.length() > 0 && matchesMedia(dest, videos)) added.add(dest);
                    else {
                        dest.delete();
                        skipped++;
                    }
                } catch (Exception ignored) {
                    dest.delete();
                    skipped++;
                }
            }
            finishImport(activity, app, added, skipped, callback);
        });
    }

    private static void copyFiles(Activity activity, List<File> sources, boolean videos, Callback callback) {
        Context app = activity.getApplicationContext();
        Toast.makeText(activity, activity.getString(R.string.import_progress, sources.size()), Toast.LENGTH_SHORT).show();
        WORKER.execute(() -> {
            List<File> added = new ArrayList<>();
            int skipped = 0;
            File targetDir = targetDirectory(app, videos);
            for (File src : sources) {
                File dest = uniqueFile(targetDir, src.getName());
                try (FileInputStream in = new FileInputStream(src);
                     FileOutputStream out = new FileOutputStream(dest)) {
                    byte[] buf = new byte[65536];
                    int read;
                    while ((read = in.read(buf)) > 0) out.write(buf, 0, read);
                    if (dest.length() > 0 && matchesMedia(dest, videos)) added.add(dest);
                    else {
                        dest.delete();
                        skipped++;
                    }
                } catch (Exception ignored) {
                    dest.delete();
                    skipped++;
                }
            }
            finishImport(activity, app, added, skipped, callback);
        });
    }

    private static void finishImport(Activity activity, Context app, List<File> added, int skipped, Callback callback) {
        if (!added.isEmpty()) ThumbCache.ensure(app);
        MAIN.post(() -> {
            String message = activity.getString(R.string.import_done, added.size());
            if (skipped > 0) message += " " + activity.getString(R.string.import_skipped, skipped);
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
            if (callback != null) callback.onImported(added);
        });
    }

    private static File targetDirectory(Context context, boolean videos) {
        File dir = new File(context.getExternalFilesDir(null), videos ? "videos" : "wallpapers");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static String queryName(ContentResolver cr, Uri uri, boolean videos) {
        String name = null;
        try (Cursor c = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (Exception ignored) {
        }
        if (name == null || name.trim().isEmpty()) {
            name = "import_" + System.currentTimeMillis() + (videos ? ".mp4" : ".jpg");
        }
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    static File uniqueFile(File dir, String rawName) {
        File candidate = new File(dir, rawName);
        if (!candidate.exists()) return candidate;
        int dot = rawName.lastIndexOf('.');
        String stem = dot > 0 ? rawName.substring(0, dot) : rawName;
        String ext = dot > 0 ? rawName.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            File next = new File(dir, stem + "-" + i + ext);
            if (!next.exists()) return next;
        }
        return new File(dir, stem + "-" + System.currentTimeMillis() + ext);
    }

    private static TextView makePill(Context ctx, String text, boolean primary) {
        float d = ctx.getResources().getDisplayMetrics().density;
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(primary ? 0xFFBBF7D0 : 0xFFFFFFFF);
        tv.setTextSize(13);
        tv.setFocusable(true);
        tv.setClickable(true);
        tv.setPadding(Math.round(14 * d), Math.round(8 * d), Math.round(14 * d), Math.round(8 * d));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(primary ? 0x384ADE80 : 0x1AFFFFFF);
        bg.setCornerRadius(999 * d);
        bg.setStroke(Math.round(1.5f * d), primary ? 0xA64ADE80 : 0x29FFFFFF);
        tv.setBackground(bg);
        tv.setOnFocusChangeListener((v, focused) -> {
            bg.setStroke(Math.round(2 * d), focused ? 0xFFFFFFFF : (primary ? 0xA64ADE80 : 0x29FFFFFF));
            bg.setColor(focused ? 0x33FFFFFF : (primary ? 0x384ADE80 : 0x1AFFFFFF));
        });
        return tv;
    }

    private static TextView makeRow(Context ctx, String text, boolean checked) {
        float d = ctx.getResources().getDisplayMetrics().density;
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextColor(checked ? 0xFFBBF7D0 : 0xFFFFFFFF);
        tv.setTextSize(14);
        tv.setSingleLine(true);
        tv.setFocusable(true);
        tv.setClickable(true);
        tv.setPadding(Math.round(14 * d), Math.round(10 * d), Math.round(14 * d), Math.round(10 * d));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Math.round(6 * d);
        tv.setLayoutParams(lp);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(checked ? 0x294ADE80 : 0x12FFFFFF);
        bg.setCornerRadius(10 * d);
        bg.setStroke(Math.round(1.5f * d), checked ? 0x994ADE80 : 0x00000000);
        tv.setBackground(bg);
        tv.setOnFocusChangeListener((v, focused) ->
                bg.setStroke(Math.round(2 * d), focused ? 0xFFFFFFFF : (checked ? 0x994ADE80 : 0x00000000)));
        return tv;
    }
}
