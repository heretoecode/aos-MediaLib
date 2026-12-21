// Copyright 2026 Courville Software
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

import java.io.IOException;
import java.nio.channels.ClosedChannelException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Enumeration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicLong;

import javax.servlet.Servlet;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.handler.HandlerWrapper;
import org.eclipse.jetty.server.handler.ErrorHandler;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.servlet.ServletContextHandler;
import org.eclipse.jetty.servlet.ServletHolder;
import org.jupnp.transport.spi.ServletContainerAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Nova-specific Jetty servlet container that adds backoff on accept() failures.
 * <p>
 * On some Android devices, {@code ServerSocketChannelImpl.accept0()} can throw
 * {@code IOException: Invalid argument} in a tight loop, flooding logcat with
 * thousands of error lines per second. This implementation overrides the
 * {@link ServerConnector#accept(int)} method to sleep 1 second before retrying
 * on failure, preventing the log storm.
 * </p>
 */
public class NovaJettyServletContainer implements ServletContainerAdapter {

    private static final Logger logger = LoggerFactory.getLogger(NovaJettyServletContainer.class);

    public static final NovaJettyServletContainer INSTANCE = new NovaJettyServletContainer();

    protected Server server;

    private NovaJettyServletContainer() {
        resetServer();
    }

    @Override
    public synchronized void setExecutorService(ExecutorService executorService) {
        // the Jetty server has its own QueuedThreadPool
    }

    @Override
    public synchronized int addConnector(String host, int port) throws IOException {
        ServerConnector connector = new ServerConnector(server) {
            private static final long BACKOFF_MS = 1000;
            private static final long LOG_INTERVAL_MS = 60000;
            private final AtomicLong lastLogTime = new AtomicLong(0);
            private final AtomicLong failCount = new AtomicLong(0);

            @Override
            public void accept(int acceptorID) throws IOException {
                while (true) {
                    try {
                        super.accept(acceptorID);
                        // Reset on success
                        failCount.set(0);
                        return;
                    } catch (ClosedChannelException e) {
                        throw e;
                    } catch (IOException e) {
                        long count = failCount.incrementAndGet();
                        long now = System.currentTimeMillis();
                        long lastLog = lastLogTime.get();
                        if (count == 1 || now - lastLog >= LOG_INTERVAL_MS) {
                            lastLogTime.set(now);
                            logger.warn("accept() failed ({} failures since last log): {}",
                                    count, e.getMessage());
                            failCount.set(0);
                        }
                        try {
                            Thread.sleep(BACKOFF_MS);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            throw e;
                        }
                    }
                }
            }
        };
        connector.getConnectionFactory(HttpConnectionFactory.class).getHttpConfiguration().setSendServerVersion(false);
        connector.getConnectionFactory(HttpConnectionFactory.class).getHttpConfiguration().setSendXPoweredBy(false);
        connector.setHost(host);
        connector.setPort(port);

        // Open immediately so we can get the assigned local port
        connector.open();

        // Only add if open() succeeded
        server.addConnector(connector);

        // starts the connector if the server is started (server starts all connectors when started)
        if (server.isStarted()) {
            try {
                connector.start();
            } catch (Exception e) {
                logger.warn("Couldn't start connector: {}", connector, e);
                throw new RuntimeException("Couldn't start connector", e);
            }
        }
        return connector.getLocalPort();
    }

    @Override
    public synchronized void registerServlet(String contextPath, Servlet servlet) {
        if (server.getHandler() != null) {
            logger.trace("Server handler is already set: {}", server.getHandler());
            return;
        }
        logger.info("Registering UPnP servlet under context path: {}", contextPath);
        ServletContextHandler servletHandler = new ServletContextHandler(ServletContextHandler.NO_SESSIONS);
        if (contextPath != null && !contextPath.isEmpty()) {
            servletHandler.setContextPath(contextPath);
        }
        servletHandler.setErrorHandler(new PrivateErrorHandler());
        final ServletHolder s = new ServletHolder(servlet);
        servletHandler.addServlet(s, "/*");
        HandlerWrapper framingBoundary = new HandlerWrapper() {
            @Override public void handle(String target, Request base, HttpServletRequest request,
                                         HttpServletResponse response) throws IOException, ServletException {
                // UPnP carries one message per exchange; do not reuse a legacy-parser
                // connection after a peer supplied ambiguous framing. jUPnP's client
                // already sends Connection: close for the same protocol.
                response.setHeader("Connection", "close");
                if (!validFraming(request)) {
                    response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                    response.setContentLength(0);
                    base.setHandled(true);
                    return;
                }
                super.handle(target, base, request, response);
            }
        };
        framingBoundary.setHandler(servletHandler);
        server.setHandler(framingBoundary);
    }

    @Override
    public synchronized void startIfNotRunning() {
        if (!server.isStarted() && !server.isStarting()) {
            logger.info("Starting Jetty server... ");
            try {
                server.start();
            } catch (Exception e) {
                logger.error("Couldn't start Jetty server", e);
                throw new RuntimeException(e);
            }
        }
    }

    @Override
    public synchronized void stopIfRunning() {
        if (!server.isStopped() && !server.isStopping()) {
            logger.info("Stopping Jetty server...");
            try {
                server.stop();
            } catch (Exception e) {
                logger.error("Couldn't stop Jetty server", e);
                throw new RuntimeException(e);
            } finally {
                resetServer();
            }
        }
    }

    protected void resetServer() {
        server = new Server(); // Has its own QueuedThreadPool
        PrivateErrorHandler errors = new PrivateErrorHandler();
        errors.setServer(server);
        server.addBean(errors);
    }
    private static boolean validFraming(HttpServletRequest request) {
        Enumeration<String> lengths = request.getHeaders("Content-Length");
        boolean hasLength = lengths.hasMoreElements();
        if (hasLength) {
            String length = lengths.nextElement();
            if (lengths.hasMoreElements() || length == null || length.isEmpty()) return false;
            for (int i = 0; i < length.length(); i++) {
                char c = length.charAt(i);
                if (c < '0' || c > '9') return false;
            }
            try { Long.parseLong(length); }
            catch (NumberFormatException invalidLength) { return false; }
        }
        Enumeration<String> encodings = request.getHeaders("Transfer-Encoding");
        if (encodings.hasMoreElements()) {
            String encoding = encodings.nextElement();
            if (hasLength || encodings.hasMoreElements() || !"chunked".equalsIgnoreCase(encoding)) return false;
        }
        return true;
    }

    // No exception message, filesystem path, request target or stack in error bodies.
    private static final class PrivateErrorHandler extends ErrorHandler {
        PrivateErrorHandler() {
            setShowStacks(false);
            setShowMessageInTitle(false);
        }
        private static byte[] body(int status) {
            return ("Request failed (" + status + ").\n").getBytes(StandardCharsets.US_ASCII);
        }
        @Override public void handle(String target, Request base, HttpServletRequest request,
                                     HttpServletResponse response) throws IOException {
            if (!response.isCommitted()) {
                int status = response.getStatus();
                byte[] bytes = body(status);
                response.reset();
                response.setStatus(status);
                response.setHeader("Connection", "close");
                response.setHeader("Cache-Control", "no-store");
                response.setContentType("text/plain;charset=US-ASCII");
                response.setContentLength(bytes.length);
                response.getOutputStream().write(bytes);
            }
            base.setHandled(true);
        }
        @Override public ByteBuffer badMessageError(int status, String reason, HttpFields fields) {
            fields.put("Content-Type", "text/plain;charset=US-ASCII");
            fields.put("Cache-Control", "no-store");
            fields.put("Connection", "close");
            return ByteBuffer.wrap(body(status));
        }
    }

}
