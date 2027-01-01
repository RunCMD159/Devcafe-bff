package de.devcafe.bff;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/** Fehlerantworten nach RFC 9457: nur Status und kurze Beschreibung, nie Werte aus der Anfrage oder Interna. */
final class Antworten {

  private Antworten() {}

  static void problem(HttpServletResponse antwort, int status, String titel) throws IOException {
    antwort.setStatus(status);
    antwort.setContentType("application/problem+json");
    antwort.getWriter().write("{\"title\":\"" + titel + "\",\"status\":" + status + "}");
  }
}
