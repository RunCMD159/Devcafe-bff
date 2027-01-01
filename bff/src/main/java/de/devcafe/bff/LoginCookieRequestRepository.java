package de.devcafe.bff;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.web.util.WebUtils;

/**
 * Pending logins in memory, bound to the cookie {@code __Host-login} (REQ-025, REQ-027).
 *
 * <p>Spring otherwise stores them in the HttpSession; then the cookie before the login would have the same name as that
 * of the session. This way both stay separate. The cookie contains only randomness: state, nonce and PKCE verifier
 * never leave the server. The binding to the browser prevents a foreign response at the callback from creating a
 * session.
 */
class LoginCookieRequestRepository implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

  static final String COOKIE = "__Host-login";
  private static final Duration VALID = Duration.ofMinutes(10);

  private record PendingLogin(OAuth2AuthorizationRequest request, Instant until) {}

  private final SecureRandom randomness = new SecureRandom();
  private final Clock clock;
  private final Map<String, PendingLogin> pending;

  LoginCookieRequestRepository(Clock clock, int atMost) {
    this.clock = clock;
    // Bounded: every call of /bff/login occupies memory (NFR-014). The oldest entry is dropped first.
    this.pending = new LinkedHashMap<>() {
      @Override
      protected boolean removeEldestEntry(Map.Entry<String, PendingLogin> oldest) {
        return size() > atMost;
      }
    };
  }

  @Override
  public synchronized void saveAuthorizationRequest(OAuth2AuthorizationRequest authorizationRequest,
      HttpServletRequest request, HttpServletResponse response) {
    if (authorizationRequest == null) {
      removeAuthorizationRequest(request, response);
      return;
    }
    var now = clock.instant();
    pending.values().removeIf(e -> !now.isBefore(e.until()));
    var bytes = new byte[32];
    randomness.nextBytes(bytes);
    var id = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    pending.put(id, new PendingLogin(authorizationRequest, now.plus(VALID)));
    storeCookie(response, id, VALID);
  }

  @Override
  public synchronized OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
    var cookie = WebUtils.getCookie(request, COOKIE);
    var entry = cookie == null ? null : pending.get(cookie.getValue());
    // Only together with the matching state: the cookie alone or the state alone is not enough.
    if (entry == null || !clock.instant().isBefore(entry.until())
        || !entry.request().getState().equals(request.getParameter("state"))) {
      return null;
    }
    return entry.request();
  }

  @Override
  public synchronized OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request,
      HttpServletResponse response) {
    var authorizationRequest = loadAuthorizationRequest(request);
    if (authorizationRequest != null) {
      // Single use.
      pending.remove(WebUtils.getCookie(request, COOKIE).getValue());
      storeCookie(response, "", Duration.ZERO);
    }
    return authorizationRequest;
  }

  private static void storeCookie(HttpServletResponse response, String value, Duration duration) {
    // Strict is enough: login.example.com and app.example.com are the same site (ADR 0003).
    response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE, value)
        .secure(true).httpOnly(true).sameSite("Strict").path("/").maxAge(duration).build().toString());
  }
}
