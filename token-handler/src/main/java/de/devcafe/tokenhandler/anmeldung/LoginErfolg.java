package de.devcafe.tokenhandler.anmeldung;

import de.devcafe.tokenhandler.ablage.Cookies;
import de.devcafe.tokenhandler.ablage.Sitzungen;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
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

  private final LoginFehler fehler;

  LoginErfolg(Sitzungen sitzungen, TokenUebergabe tokens, LoginFehler fehler) {
    this.sitzungen = sitzungen;
    this.tokens = tokens;
    this.fehler = fehler;
  }

  @Override
  public void onAuthenticationSuccess(HttpServletRequest anfrage, HttpServletResponse antwort,
      Authentication anmeldung) throws IOException {
    var benutzer = (OidcUser) anmeldung.getPrincipal();
    // Ohne Refresh Token entsteht die Session trotzdem (OAuth erlaubt das); sie trägt dann nur bis zum Ablauf des
    // Access Token. T-031 behandelt diesen Fall wie einen abgelehnten Refresh.
    OAuth2AuthorizedClient client = tokens.loadAuthorizedClient(Registrierung.KENNUNG, anmeldung, anfrage);
    var alt = Cookies.sitzung(anfrage).orElse(null);
    SecurityContextHolder.clearContext();
    String neu = null;
    try {
      neu = sitzungen.anlegen(client, benutzer.getIdToken().getTokenValue(), anzeigename(benutzer));
      // Erst nach einem Erfolg, sonst meldete ein fremder Callback ab. Eine mitgebrachte Kennung wird so ungültig
      // (Session Fixation). T-032: Hier auch die Tokens der alten Session widerrufen.
      sitzungen.loeschen(alt);
    } catch (RuntimeException e) {
      // Die Ablage ist eine Abhängigkeit, die gerade ausfällt: 503, ein neuer Versuch ist sinnvoll. Abgefangen wird
      // hier, damit die Meldung, die die Kennung nennen kann, nie in ein Log des Containers gelangt (NFR-016). Die
      // neue Session verschwindet wieder, denn die alte ließ sich vielleicht nicht beenden.
      sitzungen.entfernen(neu);
      fehler.abweisen(antwort, HttpStatus.SERVICE_UNAVAILABLE,
          "Session-Ablage (" + e.getClass().getSimpleName() + ")");
      return;
    }
    Cookies.setzeSitzung(antwort, neu);
    antwort.setStatus(HttpStatus.SEE_OTHER.value());
    antwort.setHeader(HttpHeaders.LOCATION, startseite(client.getClientRegistration().getRedirectUri()));
  }

  // Aus der eingestellten Adresse des Callbacks, nie aus der Anfrage: kein offenes Weiterleiten. Nur der Pfad, eine Ebene
  // über /bff, also samt Kontextpfad. Führende Schrägstriche werden zu einem, sonst läse der Browser einen Hostnamen.
  private static String startseite(String callback) {
    return URI.create(callback).resolve("..").getRawPath().replaceFirst("^/+", "/");
  }

  static String anzeigename(OidcUser benutzer) {
    return Stream.of(benutzer.getFullName(), benutzer.getPreferredUsername())
        .filter(n -> n != null && !n.isBlank())
        .findFirst()
        .orElse(benutzer.getSubject());
  }
}
