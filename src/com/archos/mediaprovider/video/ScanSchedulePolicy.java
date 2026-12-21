package com.archos.mediaprovider.video;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.preference.PreferenceManager;

/** Successful completion time is distinct from the old request/service-stop timestamp. */
public final class ScanSchedulePolicy
{
    public static final int HOUR_MS = 60 * 60 * 1000;
    public static final String LAST_COMPLETED = "supernova_last_completed_scan_utc";

    public static boolean dueOnOpen(SharedPreferences preferences, long now)
    {
        if (!preferences.getBoolean("auto_rescan_on_app_restart", false))
            return false;
        long completed = preferences.getLong(LAST_COMPLETED, 0);
        return completed <= 0 || now > completed && now - completed > HOUR_MS;
    }

    public static void completed(Context context)
    {
        PreferenceManager.getDefaultSharedPreferences(context)
            .edit()
            .putLong(LAST_COMPLETED, System.currentTimeMillis())
            .apply();
    }

    private ScanSchedulePolicy()
    {
    }
}
