package com.archos.mediaprovider.video;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.app.Application;
import android.content.Intent;
import java.io.IOException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class) @Config(application = Application.class, sdk = 30) public class ScanFailureTest
{
    @Test public void firstCauseSurvivesCleanupAndNextSourceDoesNotInheritIt()
    {
        ScanFailure.begin();
        ScanFailure.record("root_resolution", new IOException("HTTP 401"));
        ScanFailure.record("batch_completion", new IllegalStateException("later"));
        Intent failed = ScanFailure.attach(new Intent());
        assertEquals("root_resolution", failed.getStringExtra("failure_stage"));
        assertEquals("java.io.IOException", failed.getStringExtra("failure_class"));
        assertTrue(failed.getStringExtra("failure_trace").contains("HTTP 401"));
        ScanFailure.begin();
        ScanFailure.stage("directory_listing");
        assertEquals("directory_listing", ScanFailure.attach(new Intent()).getStringExtra("failure_stage"));
    }
}
