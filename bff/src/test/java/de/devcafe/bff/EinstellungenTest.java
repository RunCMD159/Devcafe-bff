package de.devcafe.bff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EinstellungenTest {

  @TempDir Path ordner;

  @Test
  @DisplayName("REQ-048: Ein fehlendes oder leeres Client-Secret bricht ab und nennt die Einstellung")
  void ohneSecret() throws Exception {
    var leer = Files.createFile(ordner.resolve("leer"));
    for (var datei : new Path[] {ordner.resolve("fehlt"), leer}) {
      assertThatThrownBy(() -> einstellungen(datei).clientSecret())
          .isInstanceOf(IllegalStateException.class).hasMessageContaining("bff.client-secret-datei");
    }
  }

  @Test
  @DisplayName("REQ-048: Das Secret wird aus der Datei gelesen und erscheint nicht in toString")
  void ausDatei() throws Exception {
    var datei = Files.writeString(ordner.resolve("s"), "sehr-geheim\n");

    assertThat(einstellungen(datei).clientSecret()).isEqualTo("sehr-geheim");
    assertThat(einstellungen(datei).toString()).doesNotContain("sehr-geheim");
  }

  private static BffEinstellungen einstellungen(Path datei) {
    return new BffEinstellungen("https://login.example.com/realms/devcafe", datei,
        URI.create("http://bestell-api:8080"), "bestell-bff", "https://app.example.com/bff/callback");
  }
}
