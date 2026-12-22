package com.archos.mediascraper;

import static org.junit.Assert.assertEquals;

import android.app.Application;
import android.app.Service;
import androidx.lifecycle.LifecycleRegistry;
import androidx.lifecycle.ProcessLifecycleOwner;
import com.archos.mediaprovider.video.NetworkScannerServiceVideo;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** The health check (0.160.3) found each finished matching service still in memory, held by the app's lifecycle. */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 33)
public class ServicesLetGoTest
{
    @Test public void aFinishedMatchingServiceIsLetGo()
    {
        assertLetGo(AutoScrapeService.class);
    }

    @Test public void aFinishedNetworkScanIsLetGo()
    {
        assertLetGo(NetworkScannerServiceVideo.class);
    }

    private static void assertLetGo(Class<? extends Service> service)
    {
        LifecycleRegistry app = (LifecycleRegistry)ProcessLifecycleOwner.get().getLifecycle();
        int before = app.getObserverCount();
        for (int times = 0; times < 3; times++)
        {
            Robolectric.buildService(service).create().destroy();
        }
        assertEquals("watchers of the app's lifecycle left behind", before, app.getObserverCount());
    }
}
