package de.devcafe.tokenhandler.store;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.Cookie;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class CookiesTest {

  private final MockHttpServletResponse response = new MockHttpServletResponse();

  private String headerValue() {
    assertThat(response.getHeaders("Set-Cookie")).hasSize(1);
    return response.getHeader("Set-Cookie");
  }

  private static void guarded(String headerValue) {
    assertThat(headerValue.split("; ")).contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/");
    assertThat(headerValue).doesNotContainIgnoringCase("Domain");
  }

  @Test
  @DisplayName("REQ-028: __Host-session is HttpOnly, Secure, SameSite=Strict, Path=/ without Domain and without expiry date")
  void session() {
    Cookies.setSession(response, "an-id");
    assertThat(headerValue()).startsWith("__Host-session=an-id;").doesNotContain("Max-Age", "Expires");
    guarded(headerValue());
  }

  @Test
  @DisplayName("REQ-028: __Host-login carries the same attributes and expires with the pending login")
  void login() {
    Cookies.setLogin(response, "an-id", Duration.ofMinutes(10));
    assertThat(headerValue()).startsWith("__Host-login=an-id;").contains("Max-Age=600");
    guarded(headerValue());
  }

  @Test
  @DisplayName("REQ-028: Deleting overwrites the cookie with an empty one with Max-Age=0 and the same attributes")
  void delete() {
    Cookies.deleteSession(response);
    assertThat(headerValue()).startsWith("__Host-session=;").contains("Max-Age=0");
    guarded(headerValue());
    var second = new MockHttpServletResponse();
    Cookies.deleteLogin(second);
    assertThat(second.getHeader("Set-Cookie")).startsWith("__Host-login=;").contains("Max-Age=0", "Secure");
  }

  @Test
  @DisplayName("REQ-028: Only the cookie with exactly this name is read")
  void read() {
    var request = new MockHttpServletRequest();
    assertThat(Cookies.session(request)).isEmpty();
    request.setCookies(new Cookie("session", "foreign"), new Cookie("__Host-session", "a"),
        new Cookie("__Host-login", "b"));
    assertThat(Cookies.session(request)).contains("a");
    assertThat(Cookies.login(request)).contains("b");
  }
}
