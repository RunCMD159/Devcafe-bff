package de.devcafe.tokenhandler.web;

import static org.assertj.core.api.Assertions.assertThat;

import de.devcafe.tokenhandler.testserver.TestIdentityServer;
import java.net.URI;
import javax.net.ssl.SSLContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Die Anwendung liegt unter einem Kontextpfad. */
@SpringBootTest(classes = Testanwendung.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "server.servlet.context-path=/shop")
@Import(KontextpfadTest.Vertrauenswuerdig.class)
class KontextpfadTest extends HttpTest {

  private static final TestIdentityServer IDP = TestIdentityServer.starte();
  private static final String RUECKADRESSE = "https://app.example.com/shop/bff/callback";

  @TestConfiguration(proxyBeanMethods = false)
  static class Vertrauenswuerdig {
    @Bean
    SSLContext tokenHandlerSslContext() {
      return IDP.vertrauen().sslContext();
    }
  }

  @DynamicPropertySource
  static void einstellungen(DynamicPropertyRegistry registry) {
    IDP.erlaubeRueckadresse(RUECKADRESSE);
    registry.add("token-handler.issuer", IDP::issuer);
    registry.add("token-handler.client-id", IDP::clientId);
    registry.add("token-handler.client-secret", IDP::clientGeheimnis);
    registry.add("token-handler.redirect-uri", () -> RUECKADRESSE);
  }

  @Test
  @DisplayName("REQ-026: Nach dem Login führt Location zur Startseite unter dem Kontextpfad, nie zu Werten der Anfrage")
  void startseite() throws Exception {
    var beginn = sende("GET", "/shop/bff/login", null);
    var cookie = beginn.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    var ziel = IDP.anmelden(URI.create(beginn.headers().firstValue("Location").orElseThrow()));

    var antwort = sende("GET", ziel.getRawPath() + "?" + ziel.getRawQuery(), null, "Cookie", cookie,
        "X-Forwarded-Prefix", "//boese.example.org", "X-Forwarded-Host", "boese.example.org");

    assertThat(antwort.statusCode()).isEqualTo(303);
    assertThat(antwort.headers().firstValue("Location")).hasValue("/shop/");
  }
}
