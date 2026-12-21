package com.archos.mediaprovider.video;

import static org.junit.Assert.assertFalse;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import android.net.Uri;

import com.archos.filecorelibrary.MetaFile2;
import com.archos.mediacenter.filecoreextension.upnp2.MetaFileFactoryWithUpnp;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;

/**
 * Supernova 0.158.23, from NOVA (1 Dec, "keep indexed rows when a scan root or listing is unavailable"): a missing SMB
 * folder can resolve to a handle that is neither a folder nor a file. It counts as not reached, so nothing under it
 * is reconciled and its titles are kept (the seedbox's titles survive a failed scan).
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class NetworkScannerMissingFolderTest
{
    @Test
    public void aFolderThatIsNeitherFolderNorFileIsNotReached()
    {
        Uri uri = Uri.parse("smb://router/share/Movies/");
        MetaFile2 missing = mock(MetaFile2.class);
        when(missing.getUri()).thenReturn(uri);
        ServiceController<NetworkScannerServiceVideo> controller =
            Robolectric.buildService(NetworkScannerServiceVideo.class).create();
        try (MockedStatic<MetaFileFactoryWithUpnp> factory = mockStatic(MetaFileFactoryWithUpnp.class))
        {
            factory.when(() -> MetaFileFactoryWithUpnp.getMetaFileForUrl(uri)).thenReturn(missing);
            NetworkScannerServiceVideo.ScanResult result = controller.get().performScan(uri);
            assertFalse("not reached: nothing under it is reconciled", result.resolved);
            assertFalse(result.hadDbError);
        }
        finally
        {
            controller.destroy();
        }
    }
}
