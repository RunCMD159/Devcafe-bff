package de.devcafe.tokenhandler.anmeldung;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Läuft vor den Filtern von Spring Security für Login und Callback und weist ab, was diese sonst annähmen: Spring
 * verarbeitet am Callback jede Methode und bei mehrfachen Parametern den ersten.
 */
class AnmeldeFilter extends OncePerRequestFilter {

  private static final List<String> EINMALIG = List.of("code", "state", "error");

  private final RequestMatcher login;
  private final RequestMatcher callback;
  private final Registrierung registrierung;
  private final LoginFehler fehler;

  AnmeldeFilter(RequestMatcher login, RequestMatcher callback, Registrierung registrierung, LoginFehler fehler) {
    this.login = login;
    this.callback = callback;
    this.registrierung = registrierung;
    this.fehler = fehler;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest anfrage, HttpServletResponse antwort, FilterChain kette)
      throws ServletException, IOException {
    if (callback.matches(anfrage) && !eindeutig(anfrage)) {
      fehler.abweisen(antwort, HttpStatus.BAD_REQUEST, "unzulässiger Aufruf des Callbacks");
      return;
    }
    if (login.matches(anfrage)) {
      try {
        // Vorab laden: Scheiterte das erst im Filter von Spring, protokollierte er die Ausnahme und antwortete mit 500.
        registrierung.findByRegistrationId(Registrierung.KENNUNG);
      } catch (IdentityServerNichtErreichbar e) {
        fehler.abweisen(antwort, HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
        return;
      }
    }
    kette.doFilter(anfrage, antwort);
  }

  private static boolean eindeutig(HttpServletRequest anfrage) {
    return "GET".equals(anfrage.getMethod()) && EINMALIG.stream().allMatch(name -> {
      var werte = anfrage.getParameterValues(name);
      return werte == null || werte.length == 1;
    });
  }
}
