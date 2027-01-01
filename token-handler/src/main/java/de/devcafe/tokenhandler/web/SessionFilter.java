package de.devcafe.tokenhandler.web;

import de.devcafe.tokenhandler.store.Cookies;
import de.devcafe.tokenhandler.store.Sessions;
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
 * Authenticates a request solely through the cookie {@code __Host-session}, never through an {@code HttpSession} (ADR
 * 0002). Without a valid session it stays anonymous, and the filter chain answers with 401.
 */
public class SessionFilter extends OncePerRequestFilter {

  private final Sessions sessions;
  private final RequestMatcher withoutActiveSession;
  // Only for this request, for example for one answered asynchronously; nothing outlives it.
  private final SecurityContextRepository contexts = new RequestAttributeSecurityContextRepository();

  public SessionFilter(Sessions sessions, RequestMatcher withoutActiveSession) {
    this.sessions = sessions;
    this.withoutActiveSession = withoutActiveSession;
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return withoutActiveSession.matches(request);
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    var id = Cookies.session(request).orElse(null);
    if (id != null) {
      // Without the mandatory header 403 follows. This does not count as activity: otherwise a page on a neighbouring
      // subdomain whose requests send the cookie along would keep the session open indefinitely (REQ-030).
      var session = sessions.read(id, CsrfHeaderFilter.headerPresent(request));
      if (session.isPresent()) {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new SessionAuthentication(id, session.get()));
        SecurityContextHolder.setContext(context);
        contexts.saveContext(context, request, response);
      }
      // Otherwise the request stays anonymous. The cookie is not deleted here: a late 401 would otherwise remove that
      // of a login completed in the meantime. It is only deleted where the server ends the session itself.
    }
    chain.doFilter(request, response);
  }
}
