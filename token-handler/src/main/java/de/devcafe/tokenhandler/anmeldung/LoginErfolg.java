package de.devcafe.tokenhandler.anmeldung;

import de.devcafe.tokenhandler.ablage.Cookies;
import de.devcafe.tokenhandler.ablage.Sitzungen;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.stream.Stream;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;

/** Legt nach dem Login die Session an und schickt den Browser zur Startseite (REQ-026). */
class LoginErfolg implements AuthenticationSuccessHandler {

  private final Sitzungen sitzungen;
  private final TokenUebergabe tokens;

  LoginErfolg(Sitzungen sitzungen, TokenUebergabe tokens) {
    this.sitzungen = sitzungen;
    this.tokens = tokens;
  }

  @Override
  public void onAuthenticationSuccess(HttpServletRequest anfrage, HttpServletResponse antwort,
      Authentication anmeldung) {
    var benutzer = (OidcUser) anmeldung.getPrincipal();
    // Ohne Refresh Token entsteht die Session trotzdem (OAuth erlaubt das); sie trägt dann nur bis zum Ablauf des
    // Access Token. T-031 behandelt diesen Fall wie einen abgelehnten Refresh.
    OAuth2AuthorizedClient client = tokens.loadAuthorizedClient(Registrierung.KENNUNG, anmeldung, anfrage);
    var alt = Cookies.sitzung(anfrage).orElse(null);
    var neu = sitzungen.anlegen(client, benutzer.getIdToken().getTokenValue(), anzeigename(benutzer));
    // Erst nach einem Erfolg, sonst meldete ein fremder Callback ab. Eine mitgebrachte Kennung wird so ungültig
    // (Session Fixation). T-032: Hier auch die Tokens der alten Session widerrufen.
    sitzungen.loeschen(alt);
    Cookies.setzeSitzung(antwort, neu);
    SecurityContextHolder.clearContext();
    // Festes, relatives Ziel: kein offenes Weiterleiten.
    antwort.setStatus(HttpStatus.SEE_OTHER.value());
    antwort.setHeader(HttpHeaders.LOCATION, "/");
  }

  static String anzeigename(OidcUser benutzer) {
    return Stream.of(benutzer.getFullName(), benutzer.getPreferredUsername())
        .filter(n -> n != null && !n.isBlank())
        .findFirst()
        .orElse(benutzer.getSubject());
  }
}
