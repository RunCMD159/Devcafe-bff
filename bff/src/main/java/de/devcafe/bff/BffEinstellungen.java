package de.devcafe.bff;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Einstellungen des BFF. Das Client-Secret steht nur als Datei bereit, nie in Umgebung oder Konfiguration (NFR-012);
 * deshalb enthält auch dieser Datensatz nur den Pfad.
 */
@ConfigurationProperties("bff")
record BffEinstellungen(String issuer, Path clientSecretDatei, URI bestellApi, String clientId, String redirectUri) {

  String clientSecret() {
    try {
      var secret = Files.readString(clientSecretDatei).strip();
      if (!secret.isEmpty()) {
        return secret;
      }
    } catch (IOException e) {
      throw new IllegalStateException("bff.client-secret-datei ist nicht lesbar.");
    }
    throw new IllegalStateException("bff.client-secret-datei ist leer.");
  }
}
