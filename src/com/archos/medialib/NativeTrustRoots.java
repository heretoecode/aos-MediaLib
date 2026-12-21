// Copyright 2026 Supernova contributors
// SPDX-License-Identifier: Apache-2.0
package com.archos.medialib;

import android.content.Context;
import android.system.Os;
import android.util.AtomicFile;
import android.util.Base64;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import javax.net.ssl.*;

/** App-scoped system+bundled trust for API23 Java HTTPS and the native TLS stack.
 * No process-global Java socket factory or hostname verifier is replaced.
 */
public final class NativeTrustRoots {
    private static SSLSocketFactory sockets;
    private static IOException failure;
    private static boolean initialized;
    private NativeTrustRoots() {}

    public static synchronized void initialize(Context context) {
        if (initialized) return;
        initialized = true;
        try {
            TrustManagerFactory platform = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            platform.init((KeyStore)null);
            KeyStore anchors = KeyStore.getInstance(KeyStore.getDefaultType()); anchors.load(null);
            int count = 0;
            for (TrustManager manager : platform.getTrustManagers()) {
                if (manager instanceof X509TrustManager) {
                    for (X509Certificate cert : ((X509TrustManager)manager).getAcceptedIssuers())
                        anchors.setCertificateEntry("system-" + count++, cert);
                }
            }
            // These are the same roots explicitly trusted by network_security_config.
            for (String name : new String[]{"isrg_root_x1", "isrg_root_x2"}) {
                int id = context.getResources().getIdentifier(name, "raw", context.getPackageName());
                if (id != 0) try (InputStream in = context.getResources().openRawResource(id)) {
                    anchors.setCertificateEntry(name, CertificateFactory.getInstance("X.509").generateCertificate(in));
                }
            }
            if (anchors.size() == 0) throw new java.security.KeyStoreException("No trusted anchors available");
            TrustManagerFactory trusted = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()); trusted.init(anchors);
            SSLContext tls = SSLContext.getInstance("TLS"); tls.init(null, trusted.getTrustManagers(), null);
            File directory = new File(context.getNoBackupFilesDir(), "native-ca");
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot prepare native trust directory");
            Os.chmod(directory.getAbsolutePath(), 0700);
            File bundle = new File(directory, "anchors.pem"); AtomicFile atomic = new AtomicFile(bundle);
            FileOutputStream output = atomic.startWrite();
            try {
                java.util.Enumeration<String> aliases = anchors.aliases();
                while (aliases.hasMoreElements()) {
                    byte[] encoded = anchors.getCertificate(aliases.nextElement()).getEncoded();
                    output.write("-----BEGIN CERTIFICATE-----\n".getBytes(StandardCharsets.US_ASCII));
                    output.write(Base64.encode(encoded, Base64.DEFAULT));
                    output.write("-----END CERTIFICATE-----\n".getBytes(StandardCharsets.US_ASCII));
                }
                atomic.finishWrite(output); output = null;
            } finally { if (output != null) atomic.failWrite(output); }
            Os.chmod(bundle.getAbsolutePath(), 0600);
            // OpenSSL defaults consume this for direct and nested HLS HTTPS opens.
            // FFmpeg9's certificate AND hostname verification defaults remain enabled.
            Os.setenv("SSL_CERT_FILE", bundle.getAbsolutePath(), true);
            sockets = tls.getSocketFactory();
        } catch (Exception error) {
            failure = new IOException("Application TLS trust initialization failed", error);
            // Local playback may continue. Java TLS fails closed; native TLS has no
            // packaged fallback CA bypass and retains peer/hostname verification.
        }
    }

    public static synchronized void configure(HttpsURLConnection connection) throws IOException {
        if (!initialized || failure != null || sockets == null)
            throw new IOException("Application TLS trust is unavailable", failure);
        connection.setSSLSocketFactory(sockets);
        // The platform hostname verifier remains in force for this connection.
    }
}
