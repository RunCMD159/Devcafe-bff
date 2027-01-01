package de.devcafe.orderapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;

/** The signature keys come through the issuer: without HTTPS they could be exchanged on the way. */
class IssuerAddressTest {

  @ParameterizedTest
  @ValueSource(strings = {
      "https://login.example.com/realms/devcafe",
      "HTTPS://login.example.com:8443/realms/devcafe",
      "http://127.0.0.1:8080/realms/devcafe",
      "http://[::1]:8080/realms/devcafe",
      "http://localhost/realms/devcafe"})
  @DisplayName("REQ-037: HTTPS, and HTTP only to the local machine, is accepted")
  void accepted(String issuer) {
    assertThatCode(() -> new SecurityConfiguration().jwtDecoder(issuer)).doesNotThrowAnyException();
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "",
      "   ",
      "login.example.com/realms/devcafe",
      "//login.example.com/realms/devcafe",
      "https:login.example.com",
      "https:///realms/devcafe",
      "https://a b/realms/devcafe",
      "ftp://127.0.0.1/realms/devcafe",
      "http://login.example.com/realms/devcafe",
      "http://127.0.0.2/realms/devcafe",
      "http://0.0.0.0/realms/devcafe",
      "http://127.0.0.1@evil.example/realms/devcafe",
      "http://evil.example@127.0.0.1/realms/devcafe",
      "https://secret@login.example.com/realms/devcafe",
      "http://localhost.evil.example/realms/devcafe",
      "http://127.0.0.1.evil.example/realms/devcafe"})
  @DisplayName("REQ-037: A missing, faulty or unprotected issuer aborts startup without naming the value")
  void rejected(String issuer) {
    assertThatThrownBy(() -> new SecurityConfiguration().jwtDecoder(issuer))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage(SecurityConfiguration.INVALID_ISSUER)
        .hasNoCause();
  }

  @Test
  @DisplayName("REQ-037: The application does not start with HTTP to a foreign host")
  void startupAborts() {
    assertThatThrownBy(() -> SpringApplication.run(OrderApiApplication.class,
            "--server.port=0", "--order-api.issuer=http://evil.example/realms/devcafe"))
        .hasRootCauseMessage(SecurityConfiguration.INVALID_ISSUER);
    assertThat(SecurityConfiguration.INVALID_ISSUER).contains("order-api.issuer").doesNotContain("evil");
  }
}
