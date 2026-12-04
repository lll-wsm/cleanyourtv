package com.gathin.tvhome;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class VideoWallpaperFixTest {
    @Test
    public void columnIndexMapsNonContiguousValues() {
        assertEquals(0, LauncherSettingsActivity.columnIndex(4));
        assertEquals(3, LauncherSettingsActivity.columnIndex(7));
        assertEquals(4, LauncherSettingsActivity.columnIndex(8));
        assertEquals(5, LauncherSettingsActivity.columnIndex(10));
        assertEquals(6, LauncherSettingsActivity.columnIndex(12));
        assertEquals(0, LauncherSettingsActivity.columnIndex(9));
        assertEquals(0, LauncherSettingsActivity.columnIndex(0));
    }
}
