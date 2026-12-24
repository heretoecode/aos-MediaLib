package com.archos.mediacenter.filecoreextension.upnp2;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.app.Application;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Looper;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.jupnp.UpnpServiceConfiguration;
import org.jupnp.android.AndroidRouter;
import org.jupnp.android.AndroidUpnpServiceConfiguration;
import org.jupnp.model.message.OutgoingDatagramMessage;
import org.jupnp.transport.spi.DatagramIO;
import org.jupnp.transport.spi.NetworkAddressFactory;
import org.jupnp.transport.spi.StreamClient;
import org.jupnp.transport.spi.StreamServer;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowConnectivityManager;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** R379: a service is made on the screen's own thread, and opening the sockets takes a good part of a second. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29, manifest = Config.NONE, application = Application.class)
public final class NovaUpnpServiceTest
{
    /** Where the sockets were opened, each time they were. */
    private static final List<Thread> OPENED_ON = Collections.synchronizedList(new ArrayList<>());
    /** Holds the opening back, for as long as a slow network would. */
    private static CountDownLatch network;
    private static DatagramIO<?> socket;

    private ServiceController<Service> service;

    /** The app's service, over a network that opens nothing. */
    public static final class Service extends NovaUpnpService
    {
        @Override
        protected UpnpServiceConfiguration createConfiguration()
        {
            NetworkAddressFactory addresses = mock(NetworkAddressFactory.class);
            when(addresses.getNetworkInterfaces()).thenAnswer(asked -> Collections.emptyIterator());
            when(addresses.getBindAddresses())
                .thenAnswer(asked -> new ArrayList<>(List.of(InetAddress.getLoopbackAddress())).iterator());
            when(addresses.hasUsableNetwork()).thenReturn(true);
            return new AndroidUpnpServiceConfiguration()
            {
                @Override
                public NetworkAddressFactory createNetworkAddressFactory()
                {
                    OPENED_ON.add(Thread.currentThread());
                    try
                    {
                        network.await(60, TimeUnit.SECONDS);
                    }
                    catch (InterruptedException leaving)
                    {
                        throw new AssertionError(leaving);
                    }
                    return addresses;
                }

                @Override
                public DatagramIO<?> createDatagramIO(NetworkAddressFactory factory)
                {
                    return socket;
                }

                @Override
                public StreamServer<?> createStreamServer(NetworkAddressFactory factory)
                {
                    return null;
                }

                @Override
                public StreamClient<?> createStreamClient()
                {
                    return null;
                }
            };
        }

        AndroidRouter router()
        {
            return (AndroidRouter) upnpService.getRouter();
        }
    }

    private Service start(CountDownLatch held)
    {
        OPENED_ON.clear();
        network = held;
        socket = mock(DatagramIO.class);
        service = Robolectric.buildService(Service.class).create();
        return service.get();
    }

    @After
    public void stop()
    {
        network.countDown();
        service.destroy();
    }

    @Test
    public void theScreenDoesNotWaitForTheSockets() throws Exception
    {
        CountDownLatch held = new CountDownLatch(1);
        Service started = start(held);
        assertFalse("the service is there before they are", started.router().isEnabled());
        held.countDown();
        verify(socket, timeout(5000)).run();
        assertNotSame("they are opened somewhere else", Thread.currentThread(), OPENED_ON.get(0));
    }

    /** The service asks for media servers as soon as it is there: that search waits for the sockets, on its worker. */
    @Test
    public void whatIsSearchedForMeanwhileIsSentOnceTheyAreOpen() throws Exception
    {
        CountDownLatch held = new CountDownLatch(1);
        start(held);
        Thread.sleep(200);
        verify(socket, never()).send(any(OutgoingDatagramMessage.class));
        held.countDown();
        verify(socket, timeout(5000).atLeastOnce()).send(any(OutgoingDatagramMessage.class));
    }

    /** The app stopped looking before the sockets were open: they are closed again all the same. */
    @Test
    public void stoppedMeanwhileNothingStaysOpen() throws Exception
    {
        CountDownLatch held = new CountDownLatch(1);
        Service started = start(held);
        AndroidRouter router = started.router();
        service.destroy();
        held.countDown();
        verify(socket, timeout(5000)).stop();
        assertFalse(router.isEnabled());
    }

    /** R380: when a network goes, up to three seconds pass in the hope of another one. */
    @Test
    public void theScreenDoesNotWaitForAnotherNetwork()
    {
        Service started = start(new CountDownLatch(0));
        verify(socket, timeout(5000)).run();
        ShadowConnectivityManager networks =
            Shadows.shadowOf(started.getSystemService(ConnectivityManager.class));
        networks.setActiveNetworkInfo(null);
        for (NetworkInfo each : started.getSystemService(ConnectivityManager.class).getAllNetworkInfo())
        {
            Shadows.shadowOf(each).setConnectionStatus(NetworkInfo.State.DISCONNECTED);
        }
        started.sendBroadcast(new Intent(ConnectivityManager.CONNECTIVITY_ACTION));
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        verify(socket, never()).stop();
        verify(socket, timeout(20_000)).stop();
    }
}
