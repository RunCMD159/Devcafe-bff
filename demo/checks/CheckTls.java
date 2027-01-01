// Checks real TLS connections of a Java client with the generated certificates (NFR-012, NFR-013).
// Start: java CheckTls.java <material> <extra material>
import java.io.FileInputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Base64;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;

public class CheckTls {
    static Certificate certificate(Path p) throws Exception {
        try (var in = new FileInputStream(p.toFile())) {
            return CertificateFactory.getInstance("X.509").generateCertificate(in);
        }
    }

    static PrivateKey privateKey(Path p) throws Exception {
        var b64 = Files.readString(p).replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(b64)));
    }

    // Load the truststore the way a service does: PKCS12, without password.
    static KeyStore truststore(Path p) throws Exception {
        var ks = KeyStore.getInstance("PKCS12");
        try (var in = new FileInputStream(p.toFile())) {
            ks.load(in, null);
        }
        return ks;
    }

    // Returns null if the client accepts the connection, otherwise the message of the rejection.
    static String connect(Path server, String name, KeyStore trust, String host) throws Exception {
        var keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(null, null);
        keyStore.setKeyEntry("s", privateKey(server.resolve(name + ".key")), new char[0],
                new Certificate[] {certificate(server.resolve(name + ".crt")), certificate(server.resolve("ca.crt"))});
        var kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(keyStore, new char[0]);
        var serverContext = SSLContext.getInstance("TLS");
        serverContext.init(kmf.getKeyManagers(), null, null);
        var tmf = TrustManagerFactory.getInstance("PKIX");
        tmf.init(trust);
        var clientContext = SSLContext.getInstance("TLS");
        clientContext.init(null, tmf.getTrustManagers(), null);

        var loopback = InetAddress.getLoopbackAddress();
        try (var listener = (SSLServerSocket) serverContext.getServerSocketFactory().createServerSocket(0, 1, loopback)) {
            var thread = new Thread(() -> {
                try (var s = (SSLSocket) listener.accept()) {
                    s.startHandshake();
                    s.getInputStream().read();
                } catch (Exception expectedOnRejection) {
                    // The evaluation happens on the side of the client.
                }
            });
            thread.start();
            try (var raw = new Socket(loopback, listener.getLocalPort());
                    var tls = (SSLSocket) clientContext.getSocketFactory().createSocket(raw, host, raw.getPort(), true)) {
                tls.setSoTimeout(10_000);
                var p = tls.getSSLParameters();
                p.setEndpointIdentificationAlgorithm("HTTPS");
                tls.setSSLParameters(p);
                tls.startHandshake();
                return null;
            } catch (javax.net.ssl.SSLException e) {
                return String.valueOf(e.getMessage());
            } finally {
                thread.join(10_000);
            }
        }
    }

    static int failures;

    static void report(boolean good, String name, String detail) {
        System.out.println((good ? "OK " : "FAIL ") + name + (good ? "" : ": " + detail));
        if (!good) {
            failures++;
        }
    }

    public static void main(String[] args) throws Exception {
        var material = Path.of(args[0]);
        var extra = Path.of(args[1]);
        var ts = truststore(material.resolve("truststore.p12"));
        var alias = ts.aliases().nextElement();
        report(ts.size() == 1 && ts.isCertificateEntry(alias),
                "NFR-012: Java reads the truststore as trusted certificate", "entries " + ts.size());
        report(ts.getCertificate(alias).equals(certificate(material.resolve("server.crt"))),
                "NFR-013: the truststore only contains the server certificate, not the certificate authority", "other certificate");
        for (var host : new String[] {"app.example.com", "login.example.com"}) {
            var r = connect(material, "server", ts, host);
            report(r == null, "NFR-013: Java TLS client accepts " + host, r);
        }
        var r = connect(material, "server", ts, "other.example.org");
        report(r != null, "NFR-013: Java TLS client rejects a foreign host name", "accepted");

        // Certificates for foreign names, issued with the key of the same certificate authority. Java rejects them
        // because the truststore only contains the server certificate and does not trust the authority itself.
        var extraTrustStore = truststore(extra.resolve("truststore.p12"));
        var good = connect(extra, "server", extraTrustStore, "app.example.com");
        report(good == null, "NFR-013: counter check, the valid certificate of the same authority is accepted", good);
        for (var testCase : new String[][] {{"foreign", "evil.example.org"}, {"ip", "127.0.0.1"}, {"mixed", "app.example.com"}}) {
            var rejected = connect(extra, testCase[0], extraTrustStore, testCase[1]);
            report(rejected != null,
                    "NFR-013: Java TLS client rejects the certificate '" + testCase[0] + "' of the same authority for " + testCase[1],
                    "accepted");
        }

        // Known limit of the JDK, the reason for the truststore without certificate authority. If this check fails one
        // day, Java applies the constraint of the trust anchor.
        var caOnly = KeyStore.getInstance("PKCS12");
        caOnly.load(null, null);
        caOnly.setCertificateEntry("ca", certificate(extra.resolve("ca.crt")));
        report(connect(extra, "foreign", caOnly, "evil.example.org") == null,
                "NFR-013: known limit, the JDK does not apply name constraints of a trust anchor", "rejected");
        System.exit(failures == 0 ? 0 : 1);
    }
}
