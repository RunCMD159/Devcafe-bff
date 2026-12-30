package de.devcafe.tokenhandler.testserver;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateEncodingException;
import java.util.Base64;
import java.util.Map;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/**
 * Wie ein Client genau dem Zertifikat des {@link TestIdentityServer} vertraut. Die Prüfung von Kette und Hostname bleibt
 * überall eingeschaltet: Es gibt keinen TrustManager, der alles durchlässt, sonst würden die Tests Fehler verdecken, die
 * im Betrieb eine Übernahme der Verbindung erlauben.
 *
 * <p>Für eine Spring-Anwendung im Test gibt es drei Wege, in dieser Reihenfolge:
 *
 * <ol>
 *   <li>SSL-Bundle mit {@link #springEigenschaften}: gilt nur für Clients, die das Bundle nutzen.
 *   <li>Eigene HTTP-Clients mit {@link #sslContext}, etwa {@code RestClient} über
 *       {@code new JdkClientHttpRequestFactory(vertrauen.neuerHttpClient())} für Token- und Widerrufsaufrufe und
 *       {@code NimbusJwtDecoder.withJwkSetUri(...).restOperations(...)} für die Schlüssel. Gilt ebenfalls nur dort.
 *   <li>{@link #alsStandardVertrauen}: für alles, was sich nicht einstellen lässt, etwa {@code issuer-uri} (Discovery
 *       beim Start). Gilt für die ganze Test-JVM, daher nur ohne parallele Tests und immer mit try-with-resources.
 * </ol>
 */
public final class Vertrauen {

  private final Certificate zertifikat;
  private final SSLContext sslContext;
  private final Path truststore;
  private final String truststorePasswort;

  Vertrauen(Certificate zertifikat, Path truststore, String truststorePasswort) {
    this.zertifikat = zertifikat;
    this.truststore = truststore;
    this.truststorePasswort = truststorePasswort;
    try {
      var speicher = KeyStore.getInstance("PKCS12");
      speicher.load(null, null);
      speicher.setCertificateEntry("test-identity-server", zertifikat);
      try (var aus = Files.newOutputStream(truststore)) {
        speicher.store(aus, truststorePasswort.toCharArray());
      }
      var vertrauenswuerdig = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
      vertrauenswuerdig.init(speicher);
      sslContext = SSLContext.getInstance("TLS");
      sslContext.init(null, vertrauenswuerdig.getTrustManagers(), null);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Vertraut ausschließlich diesem Zertifikat. */
  public SSLContext sslContext() {
    return sslContext;
  }

  /** Neuer Client mit diesem Vertrauen; ohne automatische Weiterleitungen. Der Aufrufer schließt ihn. */
  public HttpClient neuerHttpClient() {
    return HttpClient.newBuilder().sslContext(sslContext).followRedirects(HttpClient.Redirect.NEVER).build();
  }

  /** PKCS12-Datei, lebt so lange wie der Server. */
  public Path truststore() {
    return truststore;
  }

  /** Zufälliges Wegwerf-Passwort dieses Testlaufs. */
  public String truststorePasswort() {
    return truststorePasswort;
  }

  public String zertifikatPem() {
    try {
      return "-----BEGIN CERTIFICATE-----\n"
          + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(zertifikat.getEncoded())
          + "\n-----END CERTIFICATE-----\n";
    } catch (CertificateEncodingException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Eigenschaften für ein SSL-Bundle dieses Namens, etwa für {@code @DynamicPropertySource}. */
  public Map<String, String> springEigenschaften(String bundle) {
    var praefix = "spring.ssl.bundle.jks." + bundle + ".truststore.";
    return Map.of(praefix + "location", truststore.toUri().toString(), praefix + "password", truststorePasswort,
        praefix + "type", "PKCS12");
  }

  /**
   * Setzt dieses Vertrauen als Standard der JVM ({@code SSLContext} und {@code HttpsURLConnection}), bis das Ergebnis
   * geschlossen wird. Währenddessen ist keinem anderen Server vertraut. Clients, die ihren Standard schon vorher gelesen
   * haben, bleiben unverändert.
   */
  public Standard alsStandardVertrauen() {
    try {
      var bisherContext = SSLContext.getDefault();
      var bisherFabrik = HttpsURLConnection.getDefaultSSLSocketFactory();
      SSLContext.setDefault(sslContext);
      HttpsURLConnection.setDefaultSSLSocketFactory(sslContext.getSocketFactory());
      return () -> {
        SSLContext.setDefault(bisherContext);
        HttpsURLConnection.setDefaultSSLSocketFactory(bisherFabrik);
      };
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Stellt beim Schließen den vorherigen Standard wieder her. */
  public interface Standard extends AutoCloseable {
    @Override
    void close();
  }
}
