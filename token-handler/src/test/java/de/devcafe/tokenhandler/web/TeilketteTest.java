package de.devcafe.tokenhandler.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/** Die fremde Anwendung bringt nur eine Kette für einen Teil ihrer Pfade mit, etwa für {@code /actuator/**}. */
@SpringBootTest(classes = Testanwendung.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "token-handler.issuer=https://127.0.0.1:1/realms/devcafe",
        "token-handler.client-id=bestell-bff",
        "token-handler.client-secret=nur-im-test",
        "token-handler.redirect-uri=https://app.example.com/bff/callback"})
@Import(TeilketteTest.Eigenes.class)
class TeilketteTest extends HttpTest {

  @TestConfiguration(proxyBeanMethods = false)
  static class Eigenes {

    @Bean
    SecurityFilterChain teilKette(HttpSecurity http) {
      return http.securityMatcher("/eigen").authorizeHttpRequests(a -> a.anyRequest().permitAll()).build();
    }
  }

  @Test
  @DisplayName("REQ-034: Neben einer Kette der Anwendung für einzelne Pfade bleiben alle übrigen Pfade gesperrt")
  void uebrigeGesperrt() throws Exception {
    var kennung = anmelden();

    assertThat(sende("GET", "/konto", null).statusCode()).isEqualTo(401);
    assertThat(mitKopf("GET", "/konto", kennung).statusCode()).isEqualTo(401);
    assertThat(mitKopf("POST", "/konto", kennung).statusCode()).isEqualTo(403);
    assertThat(ziele.angekommen).hasValue(0);
  }

  @Test
  @DisplayName("REQ-034: Die Pfade der Kette der Anwendung bleiben in ihrer Verantwortung")
  void eigenePfade() throws Exception {
    assertThat(sende("GET", "/eigen", null).statusCode()).isEqualTo(200);
    assertThat(mitKopf("GET", "/api/bestellungen", anmelden()).statusCode()).isEqualTo(200);
    assertThat(ziele.angekommen).hasValue(2);
  }
}
