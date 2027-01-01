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
 * How a client trusts exactly the certificate of the {@link TestIdentityServer}. The verification of chain and host
 * name stays switched on everywhere: there is no TrustManager that lets everything through, otherwise the tests would
 * hide errors that allow a takeover of the connection in operation.
 *
 * <p>For a Spring application in a test there are three ways, in this order:
 *
 * <ol>
 * <li>SSL bundle with {@link #springProperties}: applies only to clients that use the bundle.
 * <li>Own HTTP clients with {@link #sslContext}, for example {@code RestClient} via {@code new
 * JdkClientHttpRequestFactory(trust.newClient())} for token and revocation calls and {@code
 * NimbusJwtDecoder.withJwkSetUri(...).restOperations(...)} for the keys. Also applies only there.
 * <li>{@link #trustByDefault}: for everything that cannot be configured, for example {@code issuer-uri} (discovery at
 * startup). Applies to the whole test JVM, therefore only without parallel tests and always with try-with-resources.
 * </ol>
 */
public final class Trust {

  private final Certificate certificate;
  private final SSLContext sslContext;
  private final Path truststore;
  private final String truststorePassword;

  Trust(Certificate certificate, Path truststore, String truststorePassword) {
    this.certificate = certificate;
    this.truststore = truststore;
    this.truststorePassword = truststorePassword;
    try {
      var memory = KeyStore.getInstance("PKCS12");
      memory.load(null, null);
      memory.setCertificateEntry("test-identity-server", certificate);
      try (var from = Files.newOutputStream(truststore)) {
        memory.store(from, truststorePassword.toCharArray());
      }
      var trusted = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
      trusted.init(memory);
      sslContext = SSLContext.getInstance("TLS");
      sslContext.init(null, trusted.getTrustManagers(), null);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Trusts exclusively this certificate. */
  public SSLContext sslContext() {
    return sslContext;
  }

  /** New client with this trust; without automatic redirects. The caller closes it. */
  public HttpClient newClient() {
    return HttpClient.newBuilder().sslContext(sslContext).followRedirects(HttpClient.Redirect.NEVER).build();
  }

  /** PKCS12 file, lives as long as the server. */
  public Path truststore() {
    return truststore;
  }

  /** Random throwaway password of this test run. */
  public String truststorePassword() {
    return truststorePassword;
  }

  public String certificatePem() {
    try {
      return "-----BEGIN CERTIFICATE-----\n"
          + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(certificate.getEncoded())
          + "\n-----END CERTIFICATE-----\n";
    } catch (CertificateEncodingException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Properties for an SSL bundle of this name, for example for {@code @DynamicPropertySource}. */
  public Map<String, String> springProperties(String bundle) {
    var prefix = "spring.ssl.bundle.jks." + bundle + ".truststore.";
    return Map.of(prefix + "location", truststore.toUri().toString(), prefix + "password", truststorePassword,
        prefix + "type", "PKCS12");
  }

  /**
   * Sets this trust as the default of the JVM ({@code SSLContext} and {@code HttpsURLConnection}) until the result is
   * closed. Meanwhile no other server is trusted. Clients that have read their default before stay unchanged.
   */
  public Standard trustByDefault() {
    try {
      var previousContext = SSLContext.getDefault();
      var previousFactory = HttpsURLConnection.getDefaultSSLSocketFactory();
      SSLContext.setDefault(sslContext);
      HttpsURLConnection.setDefaultSSLSocketFactory(sslContext.getSocketFactory());
      return () -> {
        SSLContext.setDefault(previousContext);
        HttpsURLConnection.setDefaultSSLSocketFactory(previousFactory);
      };
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Restores the previous default on close. */
  public interface Standard extends AutoCloseable {
    @Override
    void close();
  }
}
