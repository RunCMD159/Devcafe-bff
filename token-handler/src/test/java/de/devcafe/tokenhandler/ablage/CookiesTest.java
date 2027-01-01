package de.devcafe.tokenhandler.ablage;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.Cookie;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CookiesTest {

  private final MockHttpServletResponse antwort = new MockHttpServletResponse();

  private String kopf() {
    assertThat(antwort.getHeaders("Set-Cookie")).hasSize(1);
    return antwort.getHeader("Set-Cookie");
  }

  private static void geschuetzt(String kopf) {
    assertThat(kopf.split("; ")).contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/");
    assertThat(kopf).doesNotContainIgnoringCase("Domain");
  }

  @Test
  @DisplayName("REQ-028: __Host-session ist HttpOnly, Secure, SameSite=Strict, Path=/ ohne Domain und ohne Ablaufdatum")
  void sitzung() {
    Cookies.setzeSitzung(antwort, "kennung");
    assertThat(kopf()).startsWith("__Host-session=kennung;").doesNotContain("Max-Age", "Expires");
    geschuetzt(kopf());
  }

  @Test
  @DisplayName("REQ-028: __Host-login trägt dieselben Attribute und läuft mit dem offenen Login ab")
  void login() {
    Cookies.setzeLogin(antwort, "kennung", Duration.ofMinutes(10));
    assertThat(kopf()).startsWith("__Host-login=kennung;").contains("Max-Age=600");
    geschuetzt(kopf());
  }

  @Test
  @DisplayName("REQ-028: Löschen überschreibt das Cookie leer mit Max-Age=0 und denselben Attributen")
  void loeschen() {
    Cookies.loescheSitzung(antwort);
    assertThat(kopf()).startsWith("__Host-session=;").contains("Max-Age=0");
    geschuetzt(kopf());
    var zweite = new MockHttpServletResponse();
    Cookies.loescheLogin(zweite);
    assertThat(zweite.getHeader("Set-Cookie")).startsWith("__Host-login=;").contains("Max-Age=0", "Secure");
  }

  @Test
  @DisplayName("REQ-028: Gelesen wird nur das Cookie mit genau diesem Namen")
  void lesen() {
    var anfrage = new MockHttpServletRequest();
    assertThat(Cookies.sitzung(anfrage)).isEmpty();
    anfrage.setCookies(new Cookie("session", "fremd"), new Cookie("__Host-session", "a"),
        new Cookie("__Host-login", "b"));
    assertThat(Cookies.sitzung(anfrage)).contains("a");
    assertThat(Cookies.login(anfrage)).contains("b");
  }
}
