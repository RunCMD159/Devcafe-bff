package de.devcafe.tokenhandler.login;

import de.devcafe.tokenhandler.web.ProblemResponses;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

/**
 * Every failed login ends here: no session, a response without details and exactly one log entry (REQ-027, NFR-016).
 * Invalid results in 400, an unreachable identity server in 503.
 */
class LoginFailure implements AuthenticationFailureHandler {

  private static final Logger LOG = LoggerFactory.getLogger(LoginFailure.class);

  // The error code can come from the caller. Only known ones get into the log, never free text.
  private static final Set<String> KNOWN = Set.of("access_denied", "authorization_request_not_found",
      "invalid_client", "invalid_grant", "invalid_id_token", "invalid_nonce", "invalid_request", "invalid_scope",
      "invalid_token_response", "login_required", "server_error", "temporarily_unavailable");

  @Override
  public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
      AuthenticationException error) throws IOException {
    var kind = kind(error);
    // Only type and class: messages can contain code, state or responses of the identity server.
    reject(response, unreachable(error) ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_REQUEST,
        kind + " (" + NestedExceptionUtils.getMostSpecificCause(error).getClass().getSimpleName() + ")");
  }

  /** The OAuth error code, if it is known. */
  static String kind(Throwable error) {
    var code = switch (error) {
      case OAuth2AuthenticationException e -> e.getError().getErrorCode();
      case OAuth2AuthorizationException e -> e.getError().getErrorCode();
      default -> null;
    };
    return code != null && KNOWN.contains(code) ? code : "unknown";
  }

  /** @param reason fixed or checked text, never a value from the request */
  void reject(HttpServletResponse response, HttpStatus status, String reason) throws IOException {
    LOG.warn("Login failed: {}", reason);
    ProblemResponses.problem(response, status);
  }

  // No response, an aborted or incomplete one (IOException) or a 5xx: a disruption, not an invalid login.
  private static boolean unreachable(Throwable error) {
    for (var cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof IOException || cause instanceof ResourceAccessException
          || cause instanceof HttpServerErrorException) {
        return true;
      }
    }
    return false;
  }
}
