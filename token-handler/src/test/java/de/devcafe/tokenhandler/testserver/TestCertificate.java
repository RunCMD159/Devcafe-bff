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
 * Self-signed certificate for {@code localhost} and {@code 127.0.0.1}, generated with the {@code keytool} of the
 * running JDK. New per test run (JVM) and never checked in; the private key stays only in memory after loading.
 */
record TestCertificate(Certificate certificate, SSLContext serverContext) {

  private static final String PASSWORD_VARIABLE = "TESTSERVER_STOREPASS";
  private static TestCertificate thisItem;

  static synchronized TestCertificate ofTestRun() {
    if (thisItem == null) {
      thisItem = generate();
    }
    return thisItem;
  }

  private static TestCertificate generate() {
    try {
      var directory = Files.createTempDirectory("test-identity-server-key");
      var file = directory.resolve("server.p12");
      var output = directory.resolve("keytool.log");
      var password = TestIdentityServer.randomness();
      try {
        var keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        var construction = new ProcessBuilder(keytool, "-genkeypair", "-alias", "server", "-keyalg", "RSA", "-keysize", "2048",
            "-validity", "2", "-dname", "CN=localhost", "-ext", "SAN=dns:localhost,ip:127.0.0.1", "-ext",
            "EKU=serverAuth", "-storetype", "PKCS12", "-keystore", file.toString(),
            // Via the environment, so that the password does not appear in the process list.
            "-storepass:env", PASSWORD_VARIABLE).redirectErrorStream(true).redirectOutput(output.toFile());
        construction.environment().put(PASSWORD_VARIABLE, password);
        var process = construction.start();
        if (!process.waitFor(60, TimeUnit.SECONDS)) {
          process.destroyForcibly();
          throw new IllegalStateException("keytool does not answer");
        }
        if (process.exitValue() != 0) {
          throw new IllegalStateException("keytool failed with status " + process.exitValue() + "");
        }
        var memory = KeyStore.getInstance("PKCS12");
        try (var a = Files.newInputStream(file)) {
          memory.load(a, password.toCharArray());
        }
        var key = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        key.init(memory, password.toCharArray());
        var context = SSLContext.getInstance("TLS");
        context.init(key.getKeyManagers(), null, null);
        return new TestCertificate(memory.getCertificate("server"), context);
      } finally {
        Files.deleteIfExists(file);
        Files.deleteIfExists(output);
        Files.deleteIfExists(directory);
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
