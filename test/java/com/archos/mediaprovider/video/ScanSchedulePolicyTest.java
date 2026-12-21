package com.archos.mediaprovider.video;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertEquals;

import android.app.Application;
import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 30)
public class ScanSchedulePolicyTest
{
    @Test public void restartGateHonoursExplicitOffAndStrictlyMoreThanAnHour()
    {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication());
        long completed = 10000000;
        assertFalse(ScanSchedulePolicy.dueOnOpen(prefs, completed));
        prefs.edit().putBoolean("auto_rescan_on_app_restart", true).commit();
        assertTrue(ScanSchedulePolicy.dueOnOpen(prefs, completed));
        prefs.edit().putLong(ScanSchedulePolicy.LAST_COMPLETED, completed).commit();
        assertFalse(ScanSchedulePolicy.dueOnOpen(prefs, completed - 1));
        assertFalse(ScanSchedulePolicy.dueOnOpen(prefs, completed + ScanSchedulePolicy.HOUR_MS));
        assertTrue(ScanSchedulePolicy.dueOnOpen(prefs, completed + ScanSchedulePolicy.HOUR_MS + 1));
        prefs.edit().putBoolean("auto_rescan_on_app_restart", false).commit();
        assertFalse(ScanSchedulePolicy.dueOnOpen(prefs, completed + 2L * ScanSchedulePolicy.HOUR_MS));
    }

    @Test public void failedAndCancelledImportsDoNotAdvanceTheCompletedScanTime()
    {
        Application app = RuntimeEnvironment.getApplication();
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(app);
        prefs.edit().putLong(ScanSchedulePolicy.LAST_COMPLETED, 123).commit();
        PreviewLocalImportTrace.begin(app, true);
        PreviewLocalImportTrace.finish(false, false);
        PreviewLocalImportTrace.begin(app, true);
        PreviewLocalImportTrace.finish(true, true);
        assertEquals(123, prefs.getLong(ScanSchedulePolicy.LAST_COMPLETED, 0));
        PreviewLocalImportTrace.begin(app, true);
        PreviewLocalImportTrace.finish(true, false);
        assertTrue(prefs.getLong(ScanSchedulePolicy.LAST_COMPLETED, 0) > 123);
    }
}
