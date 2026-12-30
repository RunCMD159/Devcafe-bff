package de.devcafe.bff;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.Cookie;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

class LoginCookieAblageTest {

  private final AtomicReference<Instant> jetzt = new AtomicReference<>(Instant.parse("2026-12-30T12:00:00Z"));
  private final Clock uhr = new Clock() {
    @Override
    public java.time.ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return jetzt.get();
    }
  };
  private final LoginCookieAblage ablage = new LoginCookieAblage(uhr, 2);

  @Test
  @DisplayName("REQ-027: Ein offener Login verfällt nach 10 Minuten")
  void verfaellt() {
    var cookie = speichere("a");
    jetzt.set(jetzt.get().plus(Duration.ofMinutes(10)));

    assertThat(entnimm(cookie, "a")).isNull();
  }

  @Test
  @DisplayName("REQ-027: Ein offener Login gilt kurz vor Ablauf noch und nur einmal")
  void einmal() {
    var cookie = speichere("a");
    jetzt.set(jetzt.get().plus(Duration.ofMinutes(10)).minusSeconds(1));

    assertThat(entnimm(cookie, "a")).isNotNull();
    assertThat(entnimm(cookie, "a")).isNull();
  }

  @Test
  @DisplayName("NFR-014: Die Zahl offener Logins ist begrenzt, der älteste fällt heraus")
  void begrenzt() {
    var a = speichere("a");
    var b = speichere("b");
    var c = speichere("c");

    assertThat(entnimm(a, "a")).isNull();
    assertThat(entnimm(b, "b")).isNotNull();
    assertThat(entnimm(c, "c")).isNotNull();
  }

  private Cookie speichere(String state) {
    var antwort = new MockHttpServletResponse();
    var anfrage = OAuth2AuthorizationRequest.authorizationCode()
        .clientId("c").authorizationUri("https://login.example.com/auth").state(state).build();
    ablage.saveAuthorizationRequest(anfrage, new MockHttpServletRequest(), antwort);
    var kopf = antwort.getHeader("Set-Cookie").split(";")[0].split("=", 2);
    return new Cookie(kopf[0], kopf[1]);
  }

  private OAuth2AuthorizationRequest entnimm(Cookie cookie, String state) {
    var anfrage = new MockHttpServletRequest();
    anfrage.setCookies(cookie);
    anfrage.setParameter("state", state);
    return ablage.removeAuthorizationRequest(anfrage, new MockHttpServletResponse());
  }
}
