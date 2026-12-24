package com.archos.mediaprovider.video;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.app.Application;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import com.archos.environment.ArchosUtils;
import com.archos.filecorelibrary.webdav.WebdavFile2;
import com.archos.filecorelibrary.webdav.WebdavRawLister;
import com.archos.filecorelibrary.webdav.WebdavUtils;
import com.archos.filecorelibrary.webdav.ScanIoScope;
import com.archos.mediascraper.AutoScrapeService;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.SocketPolicy;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Robolectric;
import org.robolectric.Shadows;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/** End-to-end ledger cancellation -> raw DAV call -> scanner finally, with real sockets. */
@RunWith(RobolectricTestRunner.class)
@Config(application = Application.class, sdk = 28)
public class NetworkScanTransportTest
{
    private static final String LISTING = "<d:multistatus xmlns:d=\"DAV:\"><d:response>"
                                          + "<d:href>/TV/file.mkv</d:href><d:propstat><d:prop><d:displayname>"
                                          + "x".repeat(16_384) +
                                          "</d:displayname></d:prop><d:status>HTTP/1.1 200 OK</d:status>"
                                          + "</d:propstat></d:response></d:multistatus>";

    public static class TransportScanner extends NetworkScannerServiceVideo
    {
        final AtomicInteger writesAfterListing = new AtomicInteger();

        @Override ScanResult performScan(Uri uri)
        {
            try
            {
                new WebdavRawLister(uri).getFileList();
                ScanIoScope.checkpoint();
                writesAfterListing.incrementAndGet();
                return new ScanResult(true, false);
            }
            catch (Exception failure)
            {
                return new ScanResult(false, false);
            }
        }
    }
    @Test public void silentRawListingReleasesBatchOnlyAfterCancellationUnwinds() throws Exception
    {
        exercise(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE), true);
    }

    @Test public void tricklingRawListingCannotOutliveSourceDeadline() throws Exception
    {
        exercise(new MockResponse()
                     .setResponseCode(207)
                     .setHeader("Content-Type", "application/xml")
                     .setBody(LISTING)
                     .throttleBody(1, 20, TimeUnit.MILLISECONDS),
                 true);
    }

    @Test public void disconnectTerminatesWithoutSuccessHandoff() throws Exception
    {
        exercise(new MockResponse()
                     .setResponseCode(207)
                     .setHeader("Content-Type", "application/xml")
                     .setBody(LISTING)
                     .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
                 false);
    }

    @Test public void userStopCancelsActualSilentListingWithoutSuccessfulHandoff() throws Exception
    {
        exercise(new MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE), true, true);
    }

    private void exercise(MockResponse response, boolean expire) throws Exception
    {
        exercise(response, expire, false);
    }

    private void exercise(MockResponse response, boolean expire, boolean userStop) throws Exception
    {
        Context context = RuntimeEnvironment.getApplication();
        ArchosUtils.setGlobalContext(context);
        WebdavUtils.getInstance(context);
        AutoScrapeService.resetNetworkScanCount();
        ScheduledExecutorService savedClock = NetworkScanLedger.clock;
        ScheduledExecutorService clock = mock(ScheduledExecutorService.class);
        List<Runnable> deadlines = new ArrayList<>();
        when(clock.schedule(any(Runnable.class), anyLong(), eq(TimeUnit.MILLISECONDS))).thenAnswer(call -> {
            deadlines.add(call.getArgument(0));
            return mock(ScheduledFuture.class);
        });
        NetworkScanLedger.clock = clock;
        TransportScanner service = Robolectric.buildService(TransportScanner.class).get();
        ExecutorService worker = (ExecutorService)field("mScanExecutor").get(service);
        NetworkScanLedger.Member member = null;
        try (MockWebServer server = new MockWebServer())
        {
            // Return the slow response after receiving the complete PROPFIND request.
            // QueueDispatcher.peek would throttle its upload as well as the response body.
            server.setDispatcher(new Dispatcher() {
                @Override public MockResponse dispatch(RecordedRequest request)
                {
                    if ("OPTIONS".equals(request.getMethod()))
                        return new MockResponse().setHeader("DAV", "1").setResponseCode(200);
                    return response;
                }
            });
            server.start();
            Uri uri = Uri.parse(server.url("/TV").toString()).buildUpon().scheme("webdav").build();
            WebdavUtils.peekInstance().getSardine(uri);
            WebdavFile2.uriToHttp(uri); // warm credential lookup/redirect probe before timed traversal
            assertNotNull(server.takeRequest(1, TimeUnit.SECONDS));
            member = NetworkScanLedger.register(context, List.of(uri)).get(0);
            assertTrue(NetworkScanLedger.accept(member, service));
            field("mHandler").set(service, new Handler(Looper.getMainLooper()));
            Message message = Message.obtain();
            message.what = field("MESSAGE_DO_SCAN").getInt(null);
            message.obj = uri;
            Bundle data = new Bundle();
            data.putLong(NetworkScannerServiceVideo.EXTRA_SCAN_BATCH_ID, member.batch);
            data.putString(NetworkScanLedger.EXTRA_MEMBER, member.id);
            message.setData(data);
            service.handleMessage(message);
            RecordedRequest listing = server.takeRequest(3, TimeUnit.SECONDS);
            assertNotNull(listing);
            assertEquals("PROPFIND", listing.getMethod());
            if (expire)
            {
                assertEquals(1, AutoScrapeService.getNetworkScanCount());
                if (userStop)
                    NetworkScanLedger.cancelAll();
                else
                    deadlines.get(1).run(); // real production source-deadline callback, no wall-clock wait
            }
            worker.shutdown();
            assertTrue("Call cancellation must unblock the scan executor",
                       worker.awaitTermination(60, TimeUnit.SECONDS));
            assertEquals(0, AutoScrapeService.getNetworkScanCount());
            assertEquals(0, service.writesAfterListing.get());
            assertFalse(NetworkScanLedger.pending(member));
            long successes = Shadows.shadowOf((Application)context)
                                 .getBroadcastIntents()
                                 .stream()
                                 .filter(i
                                         -> "batch_complete".equals(i.getStringExtra("phase")) ||
                                                "metadata_queued".equals(i.getStringExtra("phase")))
                                 .count();
            assertEquals(0, successes);
        }
        finally
        {
            worker.shutdownNow();
            if (member != null)
                NetworkScanLedger.reject(member);
            NetworkScanLedger.clock = savedClock;
            AutoScrapeService.resetNetworkScanCount();
        }
    }

    private static Field field(String name) throws Exception
    {
        Field field = NetworkScannerServiceVideo.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
