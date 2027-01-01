package de.devcafe.tokenhandler.login;

import de.devcafe.tokenhandler.Session;
import de.devcafe.tokenhandler.SessionEnded;
import de.devcafe.tokenhandler.store.Cookies;
import de.devcafe.tokenhandler.store.Sessions;
import de.devcafe.tokenhandler.web.ProblemResponses;
import de.devcafe.tokenhandler.web.SessionAuthentication;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * {@code POST /bff/logout} (REQ-042). Session and CSRF header are checked by the filter chain before.
 *
 * <p>Order: first the local session ends, then the refresh token is revoked. This way the logout takes effect even if
 * the identity server is down (REQ-043), and a refresh running in parallel finds no session to save into.
 */
@RestController
public class LogoutController {

  private static final Logger LOG = LoggerFactory.getLogger(LogoutController.class);

  record Logout(String logoutUrl) {}

  private final Sessions sessions;
  private final Revocation revocation;
  private final String returnAddress;

  /** @param returnAddress configured address of the application, never taken from the request (no open redirect) */
  public LogoutController(Sessions sessions, IdentityServerConnection connection, String returnAddress) {
    this.sessions = sessions;
    this.revocation = new Revocation(connection);
    this.returnAddress = returnAddress;
  }

  @PostMapping("/bff/logout")
  Logout logout(SessionAuthentication authentication, HttpServletResponse response) throws IOException {
    Optional<Session> removed;
    try {
      // A refresh running in parallel has to revoke what it still gets.
      sessions.abandonTokens(authentication.id());
      // Deleting returns the latest tokens atomically; the snapshot of the request may be outdated.
      removed = sessions.delete(authentication.id());
    } catch (RuntimeException e) {
      // The session still exists: keep the cookie, so that the user can try again. Only the class, the message may name
      // the id (NFR-016).
      LOG.warn("Logout failed: session store ({}).", e.getClass().getSimpleName());
      ProblemResponses.problem(response, HttpStatus.SERVICE_UNAVAILABLE);
      return null;
    }
    // Ended in parallel, for example by a new login: the cookie may belong to that one by now.
    var session = removed.orElseThrow(() -> new SessionEnded(false));
    Cookies.deleteSession(response);
    LOG.info("Logged out.");
    var client = session.client();
    revocation.revoke(client.getClientRegistration(), client.getRefreshToken());
    return new Logout(logoutUrl(session));
  }

  // The ID token as hint lets the identity server end its own session without asking; it grants no access to an API.
  private String logoutUrl(Session session) {
    var endpoint = session.client().getClientRegistration().getProviderDetails().getConfigurationMetadata()
        .get("end_session_endpoint");
    if (endpoint == null) {
      return returnAddress;
    }
    return UriComponentsBuilder.fromUriString(endpoint.toString())
        .queryParam("id_token_hint", "{hint}")
        .queryParam("post_logout_redirect_uri", "{return}")
        .encode()
        .buildAndExpand(session.idToken(), returnAddress)
        .toUriString();
  }
}
