package de.devcafe.tokenhandler.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Collections;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Schutz vor CSRF durch den Pflicht-Header {@code X-CSRF: 1} (REQ-034), anstelle des Token-Verfahrens von Spring.
 *
 * <p>Warum das schützt: Eine fremde Seite, auch auf einer Nachbar-Subdomain, kann diesen Header nur nach einem
 * CORS-Preflight senden, und auf geschützten Pfaden gibt es nie eine CORS-Freigabe. SameSite allein genügt nicht, weil
 * Subdomains dieselbe Site sind. Geprüft wird jede Methode, auch GET. Der Filter läuft nach der Anmeldeprüfung: erst
 * 401, dann 403 (REQ-033).
 */
public class CsrfHeaderFilter extends OncePerRequestFilter {

  private static final Logger LOG = LoggerFactory.getLogger(CsrfHeaderFilter.class);

  private final RequestMatcher ausgenommen;

  public CsrfHeaderFilter(RequestMatcher ausgenommen) {
    this.ausgenommen = ausgenommen;
  }

  /** Genau ein Header mit dem Wert 1. */
  static boolean kopfVorhanden(HttpServletRequest anfrage) {
    return List.of("1").equals(Collections.list(anfrage.getHeaders("X-CSRF")));
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest anfrage) {
    return ausgenommen.matches(anfrage);
  }

  @Override
  protected void doFilterInternal(HttpServletRequest anfrage, HttpServletResponse antwort, FilterChain kette)
      throws ServletException, IOException {
    if (!kopfVorhanden(anfrage)) {
      // Ohne Pfad und Werte: Beides bestimmt der Aufrufer (NFR-016).
      LOG.warn("Anfrage ohne gültigen Header X-CSRF abgewiesen.");
      Antworten.problem(antwort, HttpStatus.FORBIDDEN);
      return;
    }
    kette.doFilter(anfrage, antwort);
  }
}
