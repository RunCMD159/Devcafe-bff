package de.devcafe.tokenhandler.login;

import de.devcafe.tokenhandler.store.Cookies;
import de.devcafe.tokenhandler.store.PendingLogins;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

/**
 * Connects Spring Security with the pending logins instead of the {@code HttpSession}. The cookie contains only
 * randomness; state, nonce and PKCE verifier never leave the server (REQ-025, REQ-027).
 */
class LoginRequestRepository implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

  private final PendingLogins logins;
  private final Duration validity;

  LoginRequestRepository(PendingLogins logins, Duration validity) {
    this.logins = logins;
    this.validity = validity;
  }

  @Override
  public void saveAuthorizationRequest(OAuth2AuthorizationRequest login, HttpServletRequest request,
      HttpServletResponse response) {
    if (login == null) {
      removeAuthorizationRequest(request, response);
      return;
    }
    // A second login in the same browser replaces the cookie; the first callback then fails with 400.
    Cookies.setLogin(response, logins.create(login), validity);
  }

  @Override
  public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
    return Cookies.login(request).flatMap(k -> logins.read(k, request.getParameter("state"))).orElse(null);
  }

  @Override
  public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request,
      HttpServletResponse response) {
    // Usable only once. The cookie is only dropped together with its entry: a foreign response at the callback should
    // not abort the running login.
    var login = Cookies.login(request).flatMap(k -> logins.take(k, request.getParameter("state")));
    login.ifPresent(l -> Cookies.deleteLogin(response));
    return login.orElse(null);
  }
}
