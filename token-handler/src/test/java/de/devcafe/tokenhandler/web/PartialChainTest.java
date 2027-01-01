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

/** The foreign application brings only a chain for a part of its paths, for example for {@code /actuator/**}. */
@SpringBootTest(classes = TestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "token-handler.issuer=https://127.0.0.1:1/realms/devcafe",
        "token-handler.client-id=bestell-bff",
        "token-handler.client-secret=test-only",
        "token-handler.redirect-uri=https://app.example.com/bff/callback"})
@Import(PartialChainTest.Custom.class)
class PartialChainTest extends HttpTest {

  @TestConfiguration(proxyBeanMethods = false)
  static class Custom {

    @Bean
    SecurityFilterChain partialChain(HttpSecurity http) {
      return http.securityMatcher("/eigen").authorizeHttpRequests(a -> a.anyRequest().permitAll()).build();
    }
  }

  @Test
  @DisplayName("REQ-034: Next to a chain of the application for single paths all other paths stay blocked")
  void remainingBlocked() throws Exception {
    var id = logIn();

    assertThat(send("GET", "/account", null).statusCode()).isEqualTo(401);
    assertThat(withHeader("GET", "/account", id).statusCode()).isEqualTo(401);
    assertThat(withHeader("POST", "/account", id).statusCode()).isEqualTo(403);
    assertThat(targets.arrived).hasValue(0);
  }

  @Test
  @DisplayName("REQ-034: The paths of the chain of the application stay in its responsibility")
  void customPaths() throws Exception {
    assertThat(send("GET", "/eigen", null).statusCode()).isEqualTo(200);
    assertThat(withHeader("GET", "/api/bestellungen", logIn()).statusCode()).isEqualTo(200);
    assertThat(targets.arrived).hasValue(2);
  }
}
