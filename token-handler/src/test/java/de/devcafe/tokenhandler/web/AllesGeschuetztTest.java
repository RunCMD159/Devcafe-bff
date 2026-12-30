package de.devcafe.tokenhandler.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(classes = Testanwendung.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "token-handler.issuer=https://login.example.com/realms/devcafe",
        "token-handler.client-id=bestell-bff",
        "token-handler.client-secret=nur-im-test",
        "token-handler.redirect-uri=https://app.example.com/bff/callback",
        "token-handler.geschuetzte-pfade=/**"})
class AllesGeschuetztTest extends HttpTest {

  @Test
  @DisplayName("REQ-033: Auch wenn alle Pfade geschützt sind, bleiben nur Login und Callback ausgenommen")
  void nurLoginUndCallbackAusgenommen() throws Exception {
    var kennung = anmelden();

    assertThat(sende("GET", "/eigen", null).statusCode()).isEqualTo(401);
    assertThat(sende("POST", "/eigen", kennung).statusCode()).isEqualTo(403);
    assertThat(mitKopf("POST", "/eigen", kennung).statusCode()).isEqualTo(200);
    assertThat(sende("GET", "/bff/login", null).statusCode()).isEqualTo(404);
    assertThat(sende("GET", "/bff/callback", null).statusCode()).isEqualTo(404);
    assertThat(ziele.angekommen).hasValue(1);
  }
}
