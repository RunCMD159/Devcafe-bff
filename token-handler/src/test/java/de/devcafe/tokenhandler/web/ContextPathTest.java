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

/** The application lives under a context path. */
@SpringBootTest(classes = TestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = "server.servlet.context-path=/shop")
@Import(ContextPathTest.Trusted.class)
class ContextPathTest extends HttpTest {

  private static final TestIdentityServer IDP = TestIdentityServer.start();
  private static final String REDIRECT_URI = "https://app.example.com/shop/bff/callback";

  @TestConfiguration(proxyBeanMethods = false)
  static class Trusted {
    @Bean
    SSLContext tokenHandlerSslContext() {
      return IDP.trust().sslContext();
    }
  }

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry) {
    IDP.allowRedirectUri(REDIRECT_URI);
    registry.add("token-handler.issuer", IDP::issuer);
    registry.add("token-handler.client-id", IDP::clientId);
    registry.add("token-handler.client-secret", IDP::clientSecretValue);
    registry.add("token-handler.redirect-uri", () -> REDIRECT_URI);
  }

  @Test
  @DisplayName("REQ-026: After the login Location leads to the start page under the context path, never to values of the request")
  void startPage() throws Exception {
    var start = send("GET", "/shop/bff/login", null);
    var cookie = start.headers().firstValue("Set-Cookie").orElseThrow().split(";")[0];
    var target = IDP.logIn(URI.create(start.headers().firstValue("Location").orElseThrow()));

    var response = send("GET", target.getRawPath() + "?" + target.getRawQuery(), null, "Cookie", cookie,
        "X-Forwarded-Prefix", "//boese.example.org", "X-Forwarded-Host", "evil.example.org");

    assertThat(response.statusCode()).isEqualTo(303);
    assertThat(response.headers().firstValue("Location")).hasValue("/shop/");
  }
}
