package com.gathin.tvhome;

import android.app.Activity;
import android.os.Bundle;

/** Standalone activity wrapper for WallpaperPickerPanel. */
public class WallpaperPickerActivity extends Activity {
    static final String EXTRA_KIND = "kind";
    static final String KIND_STILLS = "stills";
    static final String KIND_VIDEOS = "videos";

    private WallpaperPickerPanel panel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        panel = WallpaperPickerPanel.attach(this, getIntent().getStringExtra(EXTRA_KIND), this::finish);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        MediaImporter.handleActivityResult(this, requestCode, resultCode, data);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        MediaImporter.handlePermissionResult(this, requestCode, grantResults);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (panel != null) panel.destroy();
    }
}
