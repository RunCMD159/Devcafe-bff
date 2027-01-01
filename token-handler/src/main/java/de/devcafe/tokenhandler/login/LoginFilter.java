package de.devcafe.tokenhandler.login;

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
 * Runs before the Spring Security filters for login and callback and rejects what these would otherwise accept: Spring
 * processes any method at the callback, and the first one of repeated parameters.
 */
class LoginFilter extends OncePerRequestFilter {

  private static final List<String> ONCE = List.of("code", "state", "error");

  private final RequestMatcher login;
  private final RequestMatcher callback;
  private final Registration registration;
  private final LoginFailure error;

  LoginFilter(RequestMatcher login, RequestMatcher callback, Registration registration, LoginFailure error) {
    this.login = login;
    this.callback = callback;
    this.registration = registration;
    this.error = error;
  }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    if (callback.matches(request) && !unique(request)) {
      error.reject(response, HttpStatus.BAD_REQUEST, "inadmissible call of the callback");
      return;
    }
    if (login.matches(request)) {
      try {
        // Load up front: if this only failed inside the Spring filter, it would log the exception and answer with 500.
        registration.findByRegistrationId(Registration.ID);
      } catch (IdentityServerUnreachable e) {
        error.reject(response, HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
        return;
      }
    }
    chain.doFilter(request, response);
  }

  private static boolean unique(HttpServletRequest request) {
    return "GET".equals(request.getMethod()) && ONCE.stream().allMatch(name -> {
      var values = request.getParameterValues(name);
      return values == null || values.length == 1;
    });
  }
}
