package com.archos.mediaprovider.video;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Context;
import androidx.preference.PreferenceManager;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** D10 (0.158.8): the rescan timer waits while the app is away; a time that passed runs when it is back. */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 30)
public class BackgroundWakeTest
{
    @Test public void aRescanTimeThatPassedWhileAwayIsDueAndAFutureOneIsNot()
    {
        Context context = RuntimeEnvironment.getApplication();
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putLong(NetworkScannerUtil.NEXT_RESCAN_AT, System.currentTimeMillis() - 60_000L).commit();
        assertTrue(NetworkScannerUtil.rescanDue(context));
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putLong(NetworkScannerUtil.NEXT_RESCAN_AT, System.currentTimeMillis() + 3_600_000L).commit();
        assertFalse(NetworkScannerUtil.rescanDue(context));
        NetworkScannerUtil.pauseJob(context);
    }
}
