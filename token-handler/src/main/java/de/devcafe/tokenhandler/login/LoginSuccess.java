package de.devcafe.tokenhandler.login;

import com.nimbusds.jwt.JWTParser;
import de.devcafe.tokenhandler.Session;
import de.devcafe.tokenhandler.store.Cookies;
import de.devcafe.tokenhandler.store.Sessions;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.text.ParseException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.stream.Stream;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;

/** Creates the session after the login and sends the browser to the start page (REQ-026). */
class LoginSuccess implements AuthenticationSuccessHandler {

  private final Sessions sessions;
  private final TokenHandover tokens;

  private final LoginFailure error;
  private final Revocation revocation;

  LoginSuccess(Sessions sessions, TokenHandover tokens, LoginFailure error, Revocation revocation) {
    this.sessions = sessions;
    this.tokens = tokens;
    this.error = error;
    this.revocation = revocation;
  }

  @Override
  public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
      Authentication authentication) throws IOException {
    var user = (OidcUser) authentication.getPrincipal();
    // Without a refresh token the session is still created (OAuth allows this); it then only lasts until the access
    // token expires. The refresh treats this case like a rejected refresh (REQ-040).
    OAuth2AuthorizedClient client = tokens.loadAuthorizedClient(Registration.ID, authentication, request);
    var withClock = new OAuth2AuthorizedClient(client.getClientRegistration(), client.getPrincipalName(),
        onClock(client.getAccessToken(), sessions.now()), client.getRefreshToken());
    var old = Cookies.session(request).orElse(null);
    SecurityContextHolder.clearContext();
    String renewed = null;
    var providerSession = user.getIdToken().getClaimAsString("sid");
    Optional<Session> replaced;
    try {
      renewed = sessions.create(withClock, user.getIdToken().getTokenValue(), displayName(user));
      // Only after a success, otherwise a foreign callback would log out. This invalidates an id that was brought along
      // (session fixation).
      // Marked before deleting, so that a refresh running in parallel sees it (REQ-042).
      if (sessions.peek(old).filter(s -> !sameProviderSession(s.idToken(), providerSession)).isPresent()) {
        sessions.abandonTokens(old);
      }
      replaced = sessions.delete(old);
    } catch (RuntimeException e) {
      // The store is a dependency that is currently failing: 503, another attempt makes sense. It is caught here so
      // that the message, which may name the id, never ends up in a log of the container (NFR-016). The new session
      // disappears again, because the old one may not have been ended.
      sessions.remove(renewed);
      error.reject(response, HttpStatus.SERVICE_UNAVAILABLE,
          "Session store (" + e.getClass().getSimpleName() + ")");
      return;
    }
    // The tokens of the replaced session are not held anywhere any more (REQ-042).
    replaced.filter(s -> !sameProviderSession(s.idToken(), providerSession))
        .ifPresent(s -> revocation.revoke(s.client().getClientRegistration(), s.client().getRefreshToken()));
    Cookies.setSession(response, renewed);
    response.setStatus(HttpStatus.SEE_OTHER.value());
    response.setHeader(HttpHeaders.LOCATION, startPage(client.getClientRegistration().getRedirectUri()));
  }

  /**
   * Whether both logins belong to the same session at the identity server (claim {@code sid}). Then revoking the old
   * refresh token must not happen: Keycloak ends the whole client session with it, including the tokens just issued.
   *
   * @param previousIdToken ID token of the replaced session; it was verified when that session was created
   */
  static boolean sameProviderSession(String previousIdToken, String sid) {
    if (sid == null) {
      return false;
    }
    try {
      return sid.equals(JWTParser.parse(previousIdToken).getJWTClaimsSet().getStringClaim("sid"));
    } catch (ParseException e) {
      return false;
    }
  }

  /**
   * Spring computes the expiry with the system clock, but it is checked with the clock of the library. The lifetime
   * stays, the start comes from the library.
   */
  static OAuth2AccessToken onClock(OAuth2AccessToken token, Instant start) {
    var lifetime = Duration.between(token.getIssuedAt(), token.getExpiresAt());
    return new OAuth2AccessToken(token.getTokenType(), token.getTokenValue(), start, start.plus(lifetime),
        token.getScopes());
  }

  // From the configured callback address, never from the request: no open redirect. Only the path, one level above
  // /bff, that is including the context path. Leading slashes are collapsed into one, otherwise the browser would read
  // a host name.
  private static String startPage(String callback) {
    return URI.create(callback).resolve("..").getRawPath().replaceFirst("^/+", "/");
  }

  static String displayName(OidcUser user) {
    return Stream.of(user.getFullName(), user.getPreferredUsername())
        .filter(n -> n != null && !n.isBlank())
        .findFirst()
        .orElse(user.getSubject());
  }
}
