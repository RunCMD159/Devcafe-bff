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
 * Offene Logins im Speicher, gebunden an das Cookie {@code __Host-login} (REQ-025, REQ-027).
 *
 * <p>Spring legt sie sonst in der HttpSession ab; dann hieße das Cookie vor dem Login wie das der Session. So bleiben
 * beide getrennt. Das Cookie enthält nur Zufall: state, Nonce und PKCE-Verifier verlassen den Server nicht. Die
 * Bindung an den Browser verhindert, dass eine fremde Antwort am Callback eine Session erzeugt.
 */
class LoginCookieAblage implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {

  static final String COOKIE = "__Host-login";
  private static final Duration GUELTIG = Duration.ofMinutes(10);

  private record Eintrag(OAuth2AuthorizationRequest anfrage, Instant bis) {}

  private final SecureRandom zufall = new SecureRandom();
  private final Clock uhr;
  private final Map<String, Eintrag> offene;

  LoginCookieAblage(Clock uhr, int hoechstens) {
    this.uhr = uhr;
    // Begrenzt: Jeder Aufruf von /bff/login belegt Speicher (NFR-014). Der älteste Eintrag fällt zuerst heraus.
    this.offene = new LinkedHashMap<>() {
      @Override
      protected boolean removeEldestEntry(Map.Entry<String, Eintrag> aeltester) {
        return size() > hoechstens;
      }
    };
  }

  @Override
  public synchronized void saveAuthorizationRequest(OAuth2AuthorizationRequest anfrage, HttpServletRequest request,
      HttpServletResponse response) {
    if (anfrage == null) {
      removeAuthorizationRequest(request, response);
      return;
    }
    var jetzt = uhr.instant();
    offene.values().removeIf(e -> !jetzt.isBefore(e.bis()));
    var bytes = new byte[32];
    zufall.nextBytes(bytes);
    var kennung = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    offene.put(kennung, new Eintrag(anfrage, jetzt.plus(GUELTIG)));
    setzeCookie(response, kennung, GUELTIG);
  }

  @Override
  public synchronized OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
    var cookie = WebUtils.getCookie(request, COOKIE);
    var eintrag = cookie == null ? null : offene.get(cookie.getValue());
    // Nur zusammen mit dem passenden state: Cookie allein oder state allein genügt nicht.
    if (eintrag == null || !uhr.instant().isBefore(eintrag.bis())
        || !eintrag.anfrage().getState().equals(request.getParameter("state"))) {
      return null;
    }
    return eintrag.anfrage();
  }

  @Override
  public synchronized OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request,
      HttpServletResponse response) {
    var anfrage = loadAuthorizationRequest(request);
    if (anfrage != null) {
      // Einmalnutzung.
      offene.remove(WebUtils.getCookie(request, COOKIE).getValue());
      setzeCookie(response, "", Duration.ZERO);
    }
    return anfrage;
  }

  private static void setzeCookie(HttpServletResponse response, String wert, Duration dauer) {
    // Strict genügt: login.example.com und app.example.com sind dieselbe Site (ADR 0003).
    response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE, wert)
        .secure(true).httpOnly(true).sameSite("Strict").path("/").maxAge(dauer).build().toString());
  }
}
