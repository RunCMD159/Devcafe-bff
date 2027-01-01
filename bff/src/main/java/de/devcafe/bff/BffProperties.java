package de.devcafe.bff;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties of the BFF. The client secret is available only as a file, never in the environment or configuration
 * (NFR-012); therefore this record contains only the path as well.
 */
@ConfigurationProperties("bff")
record BffProperties(String issuer, Path clientSecretFile, URI orderApi, String clientId, String redirectUri) {

  String clientSecret() {
    try {
      var secret = Files.readString(clientSecretFile).strip();
      if (!secret.isEmpty()) {
        return secret;
      }
    } catch (IOException e) {
      throw new IllegalStateException("bff.client-secret-file is not readable.");
    }
    throw new IllegalStateException("bff.client-secret-file is empty.");
  }
}
