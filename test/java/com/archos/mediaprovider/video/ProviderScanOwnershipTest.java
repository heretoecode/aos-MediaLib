package com.archos.mediaprovider.video;

import static org.junit.Assert.assertEquals;

import android.app.Application;
import android.content.Context;
import android.net.Uri;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 30)
public class ProviderScanOwnershipTest
{
    @Test public void providerOwnedRootIsNeverCountedAsFailingTraversalButOtherRootStillScans()
    {
        Context context = RuntimeEnvironment.getApplication();
        Uri provider = Uri.parse("webdavs://webdav.put.io/TV");
        Uri other = Uri.parse("smb://server/films");
        ProviderDiscoveryGate.exclude(context, "putio:123:abcdef", provider);
        for (int i = 0; i < 40; i++)
        {
            assertEquals(List.of(other), NetworkAutoRefresh.traversalRoots(context, List.of(provider, other)));
        }
        ProviderDiscoveryGate.release(context, "putio:123:abcdef");
        assertEquals(List.of(provider, other), NetworkAutoRefresh.traversalRoots(context, List.of(provider, other)));
    }
}
