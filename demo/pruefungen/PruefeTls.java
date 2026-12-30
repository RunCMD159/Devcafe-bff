// Prüft echte TLS-Verbindungen eines Java-Clients mit den erzeugten Zertifikaten (NFR-012, NFR-013).
// Start: java PruefeTls.java <material> <zusatzmaterial>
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

public class PruefeTls {
    static Certificate zertifikat(Path p) throws Exception {
        try (var in = new FileInputStream(p.toFile())) {
            return CertificateFactory.getInstance("X.509").generateCertificate(in);
        }
    }

    static PrivateKey schluessel(Path p) throws Exception {
        var b64 = Files.readString(p).replaceAll("-----[A-Z ]+-----", "").replaceAll("\\s", "");
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(b64)));
    }

    // Truststore so laden, wie es ein Dienst tut: PKCS12, ohne Kennwort.
    static KeyStore truststore(Path p) throws Exception {
        var ks = KeyStore.getInstance("PKCS12");
        try (var in = new FileInputStream(p.toFile())) {
            ks.load(in, null);
        }
        return ks;
    }

    // Liefert null, wenn der Client die Verbindung annimmt, sonst die Meldung der Ablehnung.
    static String verbinde(Path server, String name, KeyStore vertrauen, String host) throws Exception {
        var schluesselspeicher = KeyStore.getInstance("PKCS12");
        schluesselspeicher.load(null, null);
        schluesselspeicher.setKeyEntry("s", schluessel(server.resolve(name + ".key")), new char[0],
                new Certificate[] {zertifikat(server.resolve(name + ".crt")), zertifikat(server.resolve("ca.crt"))});
        var kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(schluesselspeicher, new char[0]);
        var serverKontext = SSLContext.getInstance("TLS");
        serverKontext.init(kmf.getKeyManagers(), null, null);
        var tmf = TrustManagerFactory.getInstance("PKIX");
        tmf.init(vertrauen);
        var clientKontext = SSLContext.getInstance("TLS");
        clientKontext.init(null, tmf.getTrustManagers(), null);

        var loopback = InetAddress.getLoopbackAddress();
        try (var lauscher = (SSLServerSocket) serverKontext.getServerSocketFactory().createServerSocket(0, 1, loopback)) {
            var faden = new Thread(() -> {
                try (var s = (SSLSocket) lauscher.accept()) {
                    s.startHandshake();
                    s.getInputStream().read();
                } catch (Exception erwartetBeiAblehnung) {
                    // Die Bewertung geschieht auf der Seite des Clients.
                }
            });
            faden.start();
            try (var roh = new Socket(loopback, lauscher.getLocalPort());
                    var tls = (SSLSocket) clientKontext.getSocketFactory().createSocket(roh, host, roh.getPort(), true)) {
                tls.setSoTimeout(10_000);
                var p = tls.getSSLParameters();
                p.setEndpointIdentificationAlgorithm("HTTPS");
                tls.setSSLParameters(p);
                tls.startHandshake();
                return null;
            } catch (javax.net.ssl.SSLException e) {
                return String.valueOf(e.getMessage());
            } finally {
                faden.join(10_000);
            }
        }
    }

    static int fehler;

    static void melde(boolean gut, String name, String detail) {
        System.out.println((gut ? "OK " : "FEHLER ") + name + (gut ? "" : ": " + detail));
        if (!gut) {
            fehler++;
        }
    }

    public static void main(String[] args) throws Exception {
        var material = Path.of(args[0]);
        var zusatz = Path.of(args[1]);
        var ts = truststore(material.resolve("truststore.p12"));
        var alias = ts.aliases().nextElement();
        melde(ts.size() == 1 && ts.isCertificateEntry(alias),
                "NFR-012: Java liest den Truststore als vertrauenswürdiges Zertifikat", "Einträge " + ts.size());
        melde(ts.getCertificate(alias).equals(zertifikat(material.resolve("server.crt"))),
                "NFR-013: Der Truststore enthält nur das Serverzertifikat, nicht die Zertifizierungsstelle", "anderes Zertifikat");
        for (var host : new String[] {"app.example.com", "login.example.com"}) {
            var r = verbinde(material, "server", ts, host);
            melde(r == null, "NFR-013: Java-TLS-Client nimmt " + host + " an", r);
        }
        var r = verbinde(material, "server", ts, "andere.example.org");
        melde(r != null, "NFR-013: Java-TLS-Client lehnt einen fremden Hostnamen ab", "angenommen");

        // Zertifikate für fremde Namen, mit dem Schlüssel derselben Zertifizierungsstelle ausgestellt. Java lehnt sie
        // ab, weil der Truststore nur das Serverzertifikat enthält und der Stelle selbst nicht vertraut.
        var tsZusatz = truststore(zusatz.resolve("truststore.p12"));
        var gut = verbinde(zusatz, "server", tsZusatz, "app.example.com");
        melde(gut == null, "NFR-013: Gegenprobe, das gültige Zertifikat derselben Stelle wird angenommen", gut);
        for (var fall : new String[][] {{"fremd", "boese.example.org"}, {"ip", "127.0.0.1"}, {"gemischt", "app.example.com"}}) {
            var abgelehnt = verbinde(zusatz, fall[0], tsZusatz, fall[1]);
            melde(abgelehnt != null,
                    "NFR-013: Java-TLS-Client lehnt das Zertifikat '" + fall[0] + "' derselben Stelle für " + fall[1] + " ab",
                    "angenommen");
        }

        // Bekannte Grenze des JDK, der Grund für den Truststore ohne Zertifizierungsstelle. Schlägt diese Prüfung
        // eines Tages fehl, wendet Java die Einschränkung des Vertrauensankers an.
        var nurCa = KeyStore.getInstance("PKCS12");
        nurCa.load(null, null);
        nurCa.setCertificateEntry("ca", zertifikat(zusatz.resolve("ca.crt")));
        melde(verbinde(zusatz, "fremd", nurCa, "boese.example.org") == null,
                "NFR-013: Bekannte Grenze, das JDK wendet Name Constraints eines Vertrauensankers nicht an", "abgelehnt");
        System.exit(fehler == 0 ? 0 : 1);
    }
}
