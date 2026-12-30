package de.devcafe.tokenhandler.anmeldung;

import de.devcafe.tokenhandler.web.Antworten;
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
 * Jeder gescheiterte Login endet hier: keine Session, eine Antwort ohne Einzelheiten und genau ein Log-Eintrag
 * (REQ-027, NFR-016). Ungültig ergibt 400, ein nicht erreichbarer Identity Server 503.
 */
class LoginFehler implements AuthenticationFailureHandler {

  private static final Logger LOG = LoggerFactory.getLogger(LoginFehler.class);

  // Der Fehlercode kann vom Aufrufer kommen. Nur bekannte gelangen ins Log, nie freier Text.
  private static final Set<String> BEKANNT = Set.of("access_denied", "authorization_request_not_found",
      "invalid_client", "invalid_grant", "invalid_id_token", "invalid_nonce", "invalid_request", "invalid_scope",
      "invalid_token_response", "login_required", "server_error", "temporarily_unavailable");

  @Override
  public void onAuthenticationFailure(HttpServletRequest anfrage, HttpServletResponse antwort,
      AuthenticationException fehler) throws IOException {
    var art = art(fehler);
    // Nur Art und Klasse: Meldungen können code, state oder Antworten des Identity Servers enthalten.
    abweisen(antwort, nichtErreichbar(fehler) ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_REQUEST,
        art + " (" + NestedExceptionUtils.getMostSpecificCause(fehler).getClass().getSimpleName() + ")");
  }

  /** Der OAuth-Fehlercode, wenn er bekannt ist. */
  static String art(Throwable fehler) {
    var code = switch (fehler) {
      case OAuth2AuthenticationException e -> e.getError().getErrorCode();
      case OAuth2AuthorizationException e -> e.getError().getErrorCode();
      default -> null;
    };
    return code != null && BEKANNT.contains(code) ? code : "unbekannt";
  }

  /** @param grund fester oder geprüfter Text, nie ein Wert aus der Anfrage */
  void abweisen(HttpServletResponse antwort, HttpStatus status, String grund) throws IOException {
    LOG.warn("Login fehlgeschlagen: {}", grund);
    Antworten.problem(antwort, status);
  }

  // Keine Antwort, eine abgebrochene oder unvollständige (IOException) oder ein 5xx: eine Störung, kein ungültiger Login.
  private static boolean nichtErreichbar(Throwable fehler) {
    for (var ursache = fehler; ursache != null; ursache = ursache.getCause()) {
      if (ursache instanceof IOException || ursache instanceof ResourceAccessException
          || ursache instanceof HttpServerErrorException) {
        return true;
      }
    }
    return false;
  }
}
