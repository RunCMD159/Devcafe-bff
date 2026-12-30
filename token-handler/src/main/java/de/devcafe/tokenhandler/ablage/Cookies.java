package de.devcafe.tokenhandler.ablage;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.Optional;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.web.util.WebUtils;

/** Die beiden Cookies der Library. Sie enthalten nur eine zufällige Kennung, nie ein Token (REQ-028). */
public final class Cookies {

  public static final String SITZUNG = "__Host-session";
  public static final String LOGIN = "__Host-login";

  // Ohne Max-Age: Das Cookie endet mit dem Browser; die Fristen prüft allein der Server (REQ-030).
  public static void setzeSitzung(HttpServletResponse antwort, String kennung) {
    setze(antwort, cookie(SITZUNG, kennung));
  }

  public static void loescheSitzung(HttpServletResponse antwort) {
    setze(antwort, cookie(SITZUNG, "").maxAge(Duration.ZERO));
  }

  public static void setzeLogin(HttpServletResponse antwort, String kennung, Duration gueltigkeit) {
    setze(antwort, cookie(LOGIN, kennung).maxAge(gueltigkeit));
  }

  public static void loescheLogin(HttpServletResponse antwort) {
    setze(antwort, cookie(LOGIN, "").maxAge(Duration.ZERO));
  }

  public static Optional<String> sitzung(HttpServletRequest anfrage) {
    return wert(anfrage, SITZUNG);
  }

  public static Optional<String> login(HttpServletRequest anfrage) {
    return wert(anfrage, LOGIN);
  }

  private static ResponseCookie.ResponseCookieBuilder cookie(String name, String wert) {
    // HttpOnly: für JavaScript unlesbar. Secure, Path=/ und kein Domain verlangt das Präfix __Host-; so kann auch eine
    // Nachbar-Subdomain das Cookie nicht unterschieben. Strict: keine fremde Site schickt es mit; login.example.com
    // und app.example.com sind dieselbe Site (ADR 0003).
    return ResponseCookie.from(name, wert).httpOnly(true).secure(true).sameSite("Strict").path("/");
  }

  private static void setze(HttpServletResponse antwort, ResponseCookie.ResponseCookieBuilder cookie) {
    antwort.addHeader(HttpHeaders.SET_COOKIE, cookie.build().toString());
  }

  private static Optional<String> wert(HttpServletRequest anfrage, String name) {
    return Optional.ofNullable(WebUtils.getCookie(anfrage, name)).map(c -> c.getValue());
  }

  private Cookies() {}
}
