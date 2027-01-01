package de.devcafe.bff;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Schutz vor CSRF durch den Pflicht-Header {@code X-CSRF: 1} (REQ-034), anstelle des Token-Verfahrens von Spring.
 *
 * <p>Warum das schützt: Eine fremde Seite, auch auf einer Nachbar-Subdomain, kann diesen Header nur nach einem
 * CORS-Preflight senden, und das BFF gibt nie eine CORS-Freigabe. SameSite allein genügt nicht, weil Subdomains
 * dieselbe Site sind. Der Filter läuft nach der Anmeldeprüfung (erst 401, dann 403, dann 404) und gilt für jede
 * Anfrage außer den ausdrücklich ausgenommenen; vervollständigt wird REQ-034 mit T-031 und T-033.
 */
class CsrfHeaderFilter extends OncePerRequestFilter {

  private static final Logger LOG = LoggerFactory.getLogger(CsrfHeaderFilter.class);

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    // Login und Callback sind Navigationen des Browsers und tragen nie eigene Header.
    return "GET".equals(request.getMethod())
        && ("/bff/login".equals(request.getRequestURI()) || "/bff/callback".equals(request.getRequestURI())
            || "/intern/bereit".equals(request.getRequestURI()));
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain kette)
      throws ServletException, IOException {
    if (!"1".equals(request.getHeader("X-CSRF"))) {
      // Ohne Pfad und Werte: Beides bestimmt der Aufrufer (NFR-016).
      LOG.warn("Anfrage ohne gültigen Header X-CSRF abgewiesen.");
      Antworten.problem(response, HttpServletResponse.SC_FORBIDDEN, "Forbidden");
      return;
    }
    kette.doFilter(request, response);
  }
}
