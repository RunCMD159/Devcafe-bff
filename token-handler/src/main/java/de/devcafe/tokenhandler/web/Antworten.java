package de.devcafe.tokenhandler.web;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/** Fehlerantworten nach RFC 9457: nur Status und kurze Beschreibung, nie Werte aus der Anfrage oder Interna. */
public final class Antworten {

  public static void problem(HttpServletResponse antwort, HttpStatus status) throws IOException {
    antwort.setStatus(status.value());
    antwort.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    antwort.getWriter()
        .write("{\"title\":\"" + status.getReasonPhrase() + "\",\"status\":" + status.value() + "}");
  }

  private Antworten() {}
}
