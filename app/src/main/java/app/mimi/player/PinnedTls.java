package app.mimi.player;

import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.X509TrustManager;

/** Trusts only the certificate authenticated by MIMI pairing or LAN discovery. */
final class PinnedTls {
    private final byte[] fingerprint;
    private final SSLSocketFactory sockets;
    private final HostnameVerifier hostnameVerifier;

    PinnedTls(String expectedHost, byte[] fingerprint) throws GeneralSecurityException {
        this.fingerprint = fingerprint.clone();
        // Android uses the verifier instance as part of the HTTPS connection pool key.
        hostnameVerifier = (host, session) -> {
            if (!expectedHost.equalsIgnoreCase(host)) return false;
            try {
                Certificate[] chain = session.getPeerCertificates();
                return chain.length == 1 && matches(chain[0]);
            } catch (SSLPeerUnverifiedException error) {
                return false;
            }
        };
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new X509TrustManager[]{new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                throw new CertificateException("Client certificates are not supported");
            }
            @Override public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                if (chain == null || chain.length != 1 || !matches(chain[0])) {
                    throw new CertificateException("Unexpected MIMI server certificate");
                }
                chain[0].checkValidity();
            }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        }}, null);
        sockets = context.getSocketFactory();
    }

    static byte[] unhex(String value) {
        byte[] bytes = new byte[value.length() / 2];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        return bytes;
    }

    private boolean matches(Certificate certificate) {
        try {
            return MessageDigest.isEqual(fingerprint, MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded()));
        } catch (GeneralSecurityException error) {
            return false;
        }
    }

    void configure(HttpsURLConnection conn) {
        conn.setSSLSocketFactory(sockets);
        conn.setHostnameVerifier(hostnameVerifier);
    }
}
