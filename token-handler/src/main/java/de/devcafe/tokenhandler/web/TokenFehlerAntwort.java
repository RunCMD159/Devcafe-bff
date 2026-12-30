package de.devcafe.tokenhandler.web;

import de.devcafe.tokenhandler.AccessTokenNichtVerfuegbar;
import de.devcafe.tokenhandler.SitzungBeendet;
import de.devcafe.tokenhandler.ablage.Cookies;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.springframework.core.Ordered;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.ModelAndView;

/**
 * Beantwortet die Ausnahmen von {@code AccessTokens} für Controller und {@code RouterFunction}. Er kommt vor allen
 * anderen an die Reihe: Sonst machte ein allgemeiner {@code @ExceptionHandler} der Anwendung aus einer beendeten Session
 * unbemerkt etwas anderes, und das Cookie bliebe stehen (REQ-040, REQ-041).
 */
public class TokenFehlerAntwort implements HandlerExceptionResolver, Ordered {

  @Override
  public int getOrder() {
    return Ordered.HIGHEST_PRECEDENCE;
  }

  @Override
  public ModelAndView resolveException(HttpServletRequest anfrage, HttpServletResponse antwort, Object ziel,
      Exception fehler) {
    HttpStatus status;
    if (fehler instanceof SitzungBeendet beendet) {
      // Eine schon abgeschickte Antwort nimmt weder Cookie noch Inhalt mehr an; sie gilt trotzdem als beantwortet.
      if (beendet.cookieLoeschen() && !antwort.isCommitted()) {
        Cookies.loescheSitzung(antwort);
      }
      status = HttpStatus.UNAUTHORIZED;
    } else if (fehler instanceof AccessTokenNichtVerfuegbar) {
      status = HttpStatus.SERVICE_UNAVAILABLE;
    } else {
      return null;
    }
    try {
      Antworten.problem(antwort, status);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    // Leer: Die Antwort ist geschrieben.
    return new ModelAndView();
  }
}
