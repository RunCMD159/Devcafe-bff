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
 * Protection against CSRF through the mandatory header {@code X-CSRF: 1} (REQ-034), instead of the Spring token method.
 *
 * <p>Why this protects: a foreign page, even on a neighbouring subdomain, can send this header only after a CORS
 * preflight, and the BFF never grants CORS permission. SameSite alone is not enough, because subdomains are the same
 * site. The filter runs after the authentication check (first 401, then 403, then 404) and applies to every request
 * except those explicitly excluded; REQ-034 is completed with T-031 and T-033.
 */
class CsrfHeaderFilter extends OncePerRequestFilter {

  private static final Logger LOG = LoggerFactory.getLogger(CsrfHeaderFilter.class);

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    // Login and callback are navigations of the browser and never carry custom headers.
    return "GET".equals(request.getMethod())
        && ("/bff/login".equals(request.getRequestURI()) || "/bff/callback".equals(request.getRequestURI())
            || "/internal/ready".equals(request.getRequestURI()));
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (!"1".equals(request.getHeader("X-CSRF"))) {
      // Without path and values: both are determined by the caller (NFR-016).
      LOG.warn("Rejected a request without a valid X-CSRF header.");
      ProblemResponses.problem(response, HttpServletResponse.SC_FORBIDDEN, "Forbidden");
      return;
    }
    chain.doFilter(request, response);
  }
}
