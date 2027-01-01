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

class LoginCookieRequestRepositoryTest {

  private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-30T12:00:00Z"));
  private final Clock clock = new Clock() {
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
      return now.get();
    }
  };
  private final LoginCookieRequestRepository store = new LoginCookieRequestRepository(clock, 2);

  @Test
  @DisplayName("REQ-027: A pending login lapses after 10 minutes")
  void lapses() {
    var cookie = save("a");
    now.set(now.get().plus(Duration.ofMinutes(10)));

    assertThat(takeOne(cookie, "a")).isNull();
  }

  @Test
  @DisplayName("REQ-027: A pending login is still valid shortly before expiry and only once")
  void onlyOnce() {
    var cookie = save("a");
    now.set(now.get().plus(Duration.ofMinutes(10)).minusSeconds(1));

    assertThat(takeOne(cookie, "a")).isNotNull();
    assertThat(takeOne(cookie, "a")).isNull();
  }

  @Test
  @DisplayName("NFR-014: The number of pending logins is limited, the oldest one is dropped")
  void bounded() {
    var a = save("a");
    var b = save("b");
    var c = save("c");

    assertThat(takeOne(a, "a")).isNull();
    assertThat(takeOne(b, "b")).isNotNull();
    assertThat(takeOne(c, "c")).isNotNull();
  }

  private Cookie save(String state) {
    var response = new MockHttpServletResponse();
    var request = OAuth2AuthorizationRequest.authorizationCode()
        .clientId("c").authorizationUri("https://login.example.com/auth").state(state).build();
    store.saveAuthorizationRequest(request, new MockHttpServletRequest(), response);
    var headerValue = response.getHeader("Set-Cookie").split(";")[0].split("=", 2);
    return new Cookie(headerValue[0], headerValue[1]);
  }

  private OAuth2AuthorizationRequest takeOne(Cookie cookie, String state) {
    var request = new MockHttpServletRequest();
    request.setCookies(cookie);
    request.setParameter("state", state);
    return store.removeAuthorizationRequest(request, new MockHttpServletResponse());
  }
}
