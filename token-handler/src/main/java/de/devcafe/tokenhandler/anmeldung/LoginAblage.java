package de.devcafe.tokenhandler.anmeldung;

import de.devcafe.tokenhandler.ablage.Cookies;
import de.devcafe.tokenhandler.ablage.OffeneLogins;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

/**
 * Verbindet Spring Security mit den offenen Logins statt mit der {@code HttpSession}. Das Cookie enthält nur Zufall;
 * state, Nonce und PKCE-Verifier verlassen den Server nicht (REQ-025, REQ-027).
 */
class LoginAblage implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

  private final OffeneLogins logins;
  private final Duration gueltigkeit;

  LoginAblage(OffeneLogins logins, Duration gueltigkeit) {
    this.logins = logins;
    this.gueltigkeit = gueltigkeit;
  }

  @Override
  public void saveAuthorizationRequest(OAuth2AuthorizationRequest login, HttpServletRequest anfrage,
      HttpServletResponse antwort) {
    if (login == null) {
      removeAuthorizationRequest(anfrage, antwort);
      return;
    }
    // Ein zweiter Login im selben Browser ersetzt das Cookie; der erste Callback scheitert dann mit 400.
    Cookies.setzeLogin(antwort, logins.anlegen(login), gueltigkeit);
  }

  @Override
  public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest anfrage) {
    return Cookies.login(anfrage).flatMap(k -> logins.lesen(k, anfrage.getParameter("state"))).orElse(null);
  }

  @Override
  public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest anfrage,
      HttpServletResponse antwort) {
    // Nur einmal nutzbar. Das Cookie fällt nur mit seinem Eintrag weg: Eine fremde Antwort am Callback soll den
    // laufenden Login nicht abbrechen.
    var login = Cookies.login(anfrage).flatMap(k -> logins.entnehmen(k, anfrage.getParameter("state")));
    login.ifPresent(l -> Cookies.loescheLogin(antwort));
    return login.orElse(null);
  }
}
