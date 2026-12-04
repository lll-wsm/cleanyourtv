package com.gathin.tvhome;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/** Standalone activity wrapper for LauncherSettingsPanel. */
public final class LauncherSettingsActivity extends Activity {
    static final String EXTRA_REORDER = "com.gathin.tvhome.extra.REORDER_FROM_SETTINGS";

    @Override
    protected void attachBaseContext(android.content.Context base) {
        super.attachBaseContext(LauncherLocale.wrap(base));
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LauncherSettingsPanel.attach(this, new LauncherSettingsPanel.Host() {
            @Override
            public void onSettingChanged(LauncherSettingsPanel.ChangeType type) {
                setResult(RESULT_OK);
            }

            @Override
            public void onReorder() {
                setResult(RESULT_OK, new Intent().putExtra(EXTRA_REORDER, true));
                finish();
            }

            @Override
            public void onClosed() {
                finish();
            }
        });
    }

    static int columnIndex(int value) {
        return LauncherSettingsPanel.columnIndex(value);
    }
}
