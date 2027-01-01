package de.devcafe.bff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PropertiesTest {

  @TempDir Path directory;

  @Test
  @DisplayName("REQ-048: A missing or empty client secret aborts and names the property")
  void withoutSecret() throws Exception {
    var empty = Files.createFile(directory.resolve("empty"));
    for (var file : new Path[] {directory.resolve("missing"), empty}) {
      assertThatThrownBy(() -> properties(file).clientSecret())
          .isInstanceOf(IllegalStateException.class).hasMessageContaining("bff.client-secret-file");
    }
  }

  @Test
  @DisplayName("REQ-048: The secret is read from the file and does not appear in toString")
  void fromFile() throws Exception {
    var file = Files.writeString(directory.resolve("s"), "very-secret\n");

    assertThat(properties(file).clientSecret()).isEqualTo("very-secret");
    assertThat(properties(file).toString()).doesNotContain("very-secret");
  }

  private static BffProperties properties(Path file) {
    return new BffProperties("https://login.example.com/realms/devcafe", file,
        URI.create("http://order-api:8080"), "bestell-bff", "https://app.example.com/bff/callback");
  }
}
