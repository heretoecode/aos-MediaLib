// Copyright 2025 Courville Software
//
// Licensed under the Apache License, Version 2.0 (the "License");
// you may not use this file except in compliance with the License.
// You may obtain a copy of the License at
//
//      http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing, software
// distributed under the License is distributed on an "AS IS" BASIS,
// WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
// See the License for the specific language governing permissions and
// limitations under the License.

package com.archos.mediacenter.filecoreextension.upnp2;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Looper;

import org.jupnp.UpnpServiceConfiguration;
import org.jupnp.android.AndroidRouter;
import org.jupnp.android.AndroidUpnpServiceConfiguration;
import org.jupnp.android.AndroidUpnpServiceImpl;
import org.jupnp.model.ServerClientTokens;
import org.jupnp.protocol.ProtocolFactory;
import org.jupnp.transport.RouterException;
import org.jupnp.transport.impl.ServletStreamServerConfigurationImpl;
import org.jupnp.transport.impl.ServletStreamServerImpl;
import org.jupnp.transport.impl.jetty.StreamClientConfigurationImpl;
import org.jupnp.transport.spi.NetworkAddressFactory;
import org.jupnp.transport.spi.StreamClient;
import org.jupnp.transport.spi.StreamServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CountDownLatch;

/**
 * Custom jUPnP service implementation that uses Nova-specific configuration
 * with a proper User-Agent for DLNA/UPnP server identification.
 */
public class NovaUpnpService extends AndroidUpnpServiceImpl {
    private static final Logger log = LoggerFactory.getLogger(NovaUpnpService.class);

    /**
     * The sockets and the small web server for the servers' answers. Android makes a service, and tells of a network
     * that changed, on the screen's own thread. Opening them takes a good part of a second there (R379), and jUPnP waits
     * up to three seconds for another network when one has gone (R380): both are done on a thread of their own.
     */
    private static final class Router extends AndroidRouter {
        private interface Work {
            void run() throws RouterException;
        }

        private volatile boolean ended;

        Router(UpnpServiceConfiguration configuration, ProtocolFactory protocols, Context context) {
            super(configuration, protocols, context);
        }

        @Override
        public boolean enable() throws RouterException {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                return super.enable();
            }
            // Once that thread holds the router, a search asked for meanwhile waits for the sockets, on its own worker;
            // before that it would find none and be dropped.
            try {
                elsewhere(super::enable).await();
            } catch (InterruptedException leaving) {
                Thread.currentThread().interrupt();
            }
            return true;
        }

        @Override
        protected BroadcastReceiver createConnectivityBroadcastReceiver() {
            BroadcastReceiver network = super.createConnectivityBroadcastReceiver();
            return new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent change) {
                    elsewhere(() -> network.onReceive(context, change));
                }
            };
        }

        @Override
        public void shutdown() throws RouterException {
            ended = true;
            super.shutdown();
        }

        /** Does it on a thread of its own, one thing at a time; the answer opens once that thread holds the router. */
        private CountDownLatch elsewhere(Work work) {
            CountDownLatch holds = new CountDownLatch(1);
            new Thread(() -> {
                try {
                    lock(writeLock);
                    try {
                        holds.countDown();
                        if (!ended) {
                            work.run();
                        }
                    } finally {
                        unlock(writeLock);
                    }
                } catch (RouterException | RuntimeException failed) {
                    log.error("The search for media servers could not be started", failed);
                } finally {
                    holds.countDown();
                }
            }, "upnp-router").start();
            return holds;
        }
    }

    @Override
    protected AndroidRouter createRouter(UpnpServiceConfiguration configuration, ProtocolFactory protocols,
                                         Context context) {
        return new Router(configuration, protocols, context);
    }

    @Override
    protected UpnpServiceConfiguration createConfiguration() {
        final String version = getVersionName();
        return new AndroidUpnpServiceConfiguration() {
            @Override
            public StreamClient createStreamClient() {
                return new ValidatingJettyStreamClient(
                        new StreamClientConfigurationImpl(getSyncProtocolExecutorService()) {
                            @Override
                            public String getUserAgentValue(int majorVersion, int minorVersion) {
                                ServerClientTokens tokens = new ServerClientTokens(majorVersion, minorVersion);
                                tokens.setOsName("Android");
                                tokens.setOsVersion(Build.VERSION.RELEASE);
                                tokens.setProductName("NovaVideoPlayer");
                                tokens.setProductVersion(version);
                                return tokens.toString();
                            }
                        });
            }

            @Override
            public StreamServer createStreamServer(NetworkAddressFactory networkAddressFactory) {
                return new ServletStreamServerImpl(new ServletStreamServerConfigurationImpl(
                        NovaJettyServletContainer.INSTANCE,
                        networkAddressFactory.getStreamListenPort()));
            }
        };
    }

    private String getVersionName() {
        try {
            String packageVersion = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            if (packageVersion != null && packageVersion.startsWith("v")) {
                packageVersion = packageVersion.substring(1);
            }
            return packageVersion != null ? packageVersion : "unknown";
        } catch (Exception e) {
            return "unknown";
        }
    }
}
