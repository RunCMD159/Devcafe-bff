package de.devcafe.tokenhandler.web;

import de.devcafe.tokenhandler.AccessTokenUnavailable;
import de.devcafe.tokenhandler.SessionEnded;
import de.devcafe.tokenhandler.store.Cookies;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * Answers the exceptions of {@code AccessTokens} for controllers and {@code RouterFunction}. It comes before all
 * others: otherwise a general {@code @ExceptionHandler} of the application would silently turn an ended session into
 * something else, and the cookie would remain (REQ-040, REQ-041).
 */
public class TokenErrorResponses implements HandlerExceptionResolver, Ordered {

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE;
  }

  @Override
  public ModelAndView resolveException(HttpServletRequest request, HttpServletResponse response, Object target,
      Exception error) {
    HttpStatus status;
    if (error instanceof SessionEnded ended) {
      // An already committed response accepts neither cookie nor content any more; it still counts as answered.
      if (ended.deleteCookie() && !response.isCommitted()) {
        Cookies.deleteSession(response);
      }
      status = HttpStatus.UNAUTHORIZED;
    } else if (error instanceof AccessTokenUnavailable) {
      status = HttpStatus.SERVICE_UNAVAILABLE;
    } else {
      return null;
    }
    try {
      ProblemResponses.problem(response, status);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    // Empty: the response has been written.
    return new ModelAndView();
  }
}
