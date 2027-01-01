package de.devcafe.tokenhandler.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import de.devcafe.tokenhandler.testserver.TestIdentityServer;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RegistrationTest {

  @Test
  @DisplayName("REQ-048: An untrusted identity server is reported with the class of the cause, without any values")
  void causeClass() {
    try (var idp = TestIdentityServer.start()) {
      // The certificate of the test server is not in the truststore of the JVM.
      var registration = new Registration(idp.issuer(), idp.clientId(), idp.clientSecretValue(),
          "https://app.example.com/bff/callback", List.of("openid"), new IdentityServerConnection(null));

      var error = catchThrowable(() -> registration.findByRegistrationId(Registration.ID));

      assertThat(error).isInstanceOf(IdentityServerUnreachable.class)
          .hasNoCause();
      assertThat(error.getMessage())
          .matches("Identity server unreachable \\((SunCertPathBuilderException|SSLHandshakeException)\\)");
    }
  }
}
