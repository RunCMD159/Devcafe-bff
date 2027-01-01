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
 * Protection against CSRF through the mandatory header {@code X-CSRF: 1} (REQ-034), instead of the Spring token method.
 *
 * <p>Why this protects: a foreign page, even on a neighbouring subdomain, can send this header only after a CORS
 * preflight, and on protected paths there is never a CORS permission. SameSite alone is not enough, because subdomains
 * are the same site. Every method is checked, including GET. The filter runs after the authentication check: first 401,
 * then 403 (REQ-033).
 */
public class CsrfHeaderFilter extends OncePerRequestFilter {

  private static final Logger LOG = LoggerFactory.getLogger(CsrfHeaderFilter.class);

  private final RequestMatcher excluded;

  public CsrfHeaderFilter(RequestMatcher excluded) {
    this.excluded = excluded;
  }

  /** Exactly one header with the value 1. */
  static boolean headerPresent(HttpServletRequest request) {
    return List.of("1").equals(Collections.list(request.getHeaders("X-CSRF")));
  }

  @Override
  protected boolean shouldNotFilter(HttpServletRequest request) {
    return excluded.matches(request);
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (!headerPresent(request)) {
      // Without path and values: both are determined by the caller (NFR-016).
      LOG.warn("Rejected a request without a valid X-CSRF header.");
      ProblemResponses.problem(response, HttpStatus.FORBIDDEN);
      return;
    }
    chain.doFilter(request, response);
  }
}
