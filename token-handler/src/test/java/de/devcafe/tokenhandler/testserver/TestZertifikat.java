package de.devcafe.tokenhandler.testserver;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/**
 * Selbst signiertes Zertifikat für {@code localhost} und {@code 127.0.0.1}, erzeugt mit dem {@code keytool} des
 * laufenden JDK. Je Testlauf (JVM) neu und nie eingecheckt; der private Schlüssel bleibt nach dem Laden nur im Speicher.
 */
record TestZertifikat(Certificate zertifikat, SSLContext serverKontext) {

  private static final String PASSWORT_VARIABLE = "TESTSERVER_STOREPASS";
  private static TestZertifikat dieses;

  static synchronized TestZertifikat desTestlaufs() {
    if (dieses == null) {
      dieses = erzeuge();
    }
    return dieses;
  }

  private static TestZertifikat erzeuge() {
    try {
      var ordner = Files.createTempDirectory("test-identity-server-schluessel");
      var datei = ordner.resolve("server.p12");
      var ausgabe = ordner.resolve("keytool.log");
      var passwort = TestIdentityServer.zufall();
      try {
        var keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        var bau = new ProcessBuilder(keytool, "-genkeypair", "-alias", "server", "-keyalg", "RSA", "-keysize", "2048",
            "-validity", "2", "-dname", "CN=localhost", "-ext", "SAN=dns:localhost,ip:127.0.0.1", "-ext",
            "EKU=serverAuth", "-storetype", "PKCS12", "-keystore", datei.toString(),
            // Über die Umgebung, damit das Passwort nicht in der Prozessliste steht.
            "-storepass:env", PASSWORT_VARIABLE).redirectErrorStream(true).redirectOutput(ausgabe.toFile());
        bau.environment().put(PASSWORT_VARIABLE, passwort);
        var prozess = bau.start();
        if (!prozess.waitFor(60, TimeUnit.SECONDS)) {
          prozess.destroyForcibly();
          throw new IllegalStateException("keytool antwortet nicht");
        }
        if (prozess.exitValue() != 0) {
          throw new IllegalStateException("keytool ist mit Status " + prozess.exitValue() + " gescheitert");
        }
        var speicher = KeyStore.getInstance("PKCS12");
        try (var ein = Files.newInputStream(datei)) {
          speicher.load(ein, passwort.toCharArray());
        }
        var schluessel = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        schluessel.init(speicher, passwort.toCharArray());
        var kontext = SSLContext.getInstance("TLS");
        kontext.init(schluessel.getKeyManagers(), null, null);
        return new TestZertifikat(speicher.getCertificate("server"), kontext);
      } finally {
        Files.deleteIfExists(datei);
        Files.deleteIfExists(ausgabe);
        Files.deleteIfExists(ordner);
      }
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException(e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }
}
