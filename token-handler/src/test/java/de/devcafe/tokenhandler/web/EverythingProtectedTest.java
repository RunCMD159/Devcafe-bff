package de.devcafe.tokenhandler.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(classes = TestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "token-handler.issuer=https://127.0.0.1:1/realms/devcafe",
        "token-handler.client-id=bestell-bff",
        "token-handler.client-secret=test-only",
        "token-handler.redirect-uri=https://app.example.com/bff/callback",
        "token-handler.protected-paths=/**"})
class EverythingProtectedTest extends HttpTest {

  @Test
  @DisplayName("REQ-033: Even if all paths are protected, only login and callback stay excluded")
  void onlyLoginAndCallbackExcluded() throws Exception {
    var id = logIn();

    assertThat(send("GET", "/eigen", null).statusCode()).isEqualTo(401);
    assertThat(send("POST", "/eigen", id).statusCode()).isEqualTo(403);
    assertThat(withHeader("POST", "/eigen", id).statusCode()).isEqualTo(200);
    // Without a reachable identity server and without a started login, but not 401: both are excluded.
    assertThat(send("GET", "/bff/login", null).statusCode()).isEqualTo(503);
    assertThat(send("GET", "/bff/callback", null).statusCode()).isEqualTo(400);
    assertThat(targets.arrived).hasValue(1);
  }
}
