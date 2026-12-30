package de.devcafe.tokenhandler.web;

import de.devcafe.tokenhandler.ablage.Cookies;
import de.devcafe.tokenhandler.ablage.Sitzungen;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.RequestAttributeSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Meldet eine Anfrage allein über das Cookie {@code __Host-session} an, nie über eine {@code HttpSession} (ADR 0002).
 * Ohne gültige Session bleibt sie anonym, und die Filterkette antwortet mit 401.
 */
public class SitzungsFilter extends OncePerRequestFilter {

  private final Sitzungen sitzungen;
  private final RequestMatcher ohneSitzung;
  // Nur für diese Anfrage, etwa für eine asynchron beantwortete; nichts überdauert sie.
  private final SecurityContextRepository kontexte = new RequestAttributeSecurityContextRepository();

  public SitzungsFilter(Sitzungen sitzungen, RequestMatcher ohneSitzung) {
    this.sitzungen = sitzungen;
    this.ohneSitzung = ohneSitzung;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest anfrage) {
    return ohneSitzung.matches(anfrage);
  }

  @Override
  protected void doFilterInternal(HttpServletRequest anfrage, HttpServletResponse antwort, FilterChain kette)
      throws ServletException, IOException {
    var kennung = Cookies.sitzung(anfrage).orElse(null);
    if (kennung != null) {
      // Ohne Pflicht-Header folgt 403. Das zählt nicht als Aktivität: Sonst hielte eine Seite auf einer
      // Nachbar-Subdomain, deren Anfragen das Cookie mitschicken, die Session beliebig lange offen (REQ-030).
      var sitzung = sitzungen.lesen(kennung, CsrfHeaderFilter.kopfVorhanden(anfrage));
      if (sitzung.isPresent()) {
        var kontext = SecurityContextHolder.createEmptyContext();
        kontext.setAuthentication(new SitzungsAnmeldung(kennung, sitzung.get()));
        SecurityContextHolder.setContext(kontext);
        kontexte.saveContext(kontext, anfrage, antwort);
      }
      // Sonst bleibt die Anfrage anonym. Das Cookie wird hier nicht gelöscht: Eine späte 401 entfernte sonst das eines
      // inzwischen abgeschlossenen Logins. Gelöscht wird nur, wo der Server die Session selbst beendet.
    }
    kette.doFilter(anfrage, antwort);
  }
}
