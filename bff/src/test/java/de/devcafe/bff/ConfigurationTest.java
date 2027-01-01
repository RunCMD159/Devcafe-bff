package de.devcafe.bff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.devcafe.tokenhandler.config.TokenHandlerProperties;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;

/** The shipped configuration as it starts in the container: the secret comes from a mounted file. */
@ExtendWith(OutputCaptureExtension.class)
class ConfigurationTest {

  @TempDir Path secrets;

  @Test
  @DisplayName("REQ-048: The client secret is read from the mounted file, no password is generated or printed")
  void secretFromFile(CapturedOutput output) throws Exception {
    Files.writeString(secrets.resolve("client_secret"), "file-secret-value\n");

    try (var context = start()) {
      var properties = context.getBean(TokenHandlerProperties.class);

      assertThat("file-secret-value".equals(properties.clientSecret())).isTrue();
      assertThat(properties.issuer()).isEqualTo("https://login.example.com/realms/devcafe");
      assertThat(properties.redirectUri()).isEqualTo("https://app.example.com/bff/callback");
      assertThat(context.getBean(BffProperties.class).orderApi()).hasToString("http://order-api:8080");
    }
    assertThat(output.getAll()).doesNotContain("file-secret-value", "generated security password");
  }

  @Test
  @DisplayName("REQ-048: A missing or empty client secret aborts the start and names the property")
  void withoutSecret() throws Exception {
    assertThatThrownBy(this::start).hasStackTraceContaining("token-handler.client-secret is missing");
    Files.createFile(secrets.resolve("client_secret"));
    assertThatThrownBy(this::start).hasStackTraceContaining("token-handler.client-secret is missing");
  }

  @Test
  @DisplayName("REQ-035: Without a fixed, absolute address of the order API the BFF does not start")
  void withoutTarget() throws Exception {
    Files.writeString(secrets.resolve("client_secret"), "file-secret-value");

    for (var address : new String[] {"", "order-api", "/orders", "ftp://order-api"}) {
      assertThatThrownBy(() -> start("--bff.order-api=" + address)).hasStackTraceContaining("bff.order-api");
    }
  }

  private ConfigurableApplicationContext start(String... more) {
    var arguments = new java.util.ArrayList<>(java.util.List.of("--server.port=0", "--bff.secrets-dir=" + secrets + "/"));
    arguments.addAll(java.util.List.of(more));
    return SpringApplication.run(BffApplication.class, arguments.toArray(String[]::new));
  }
}
