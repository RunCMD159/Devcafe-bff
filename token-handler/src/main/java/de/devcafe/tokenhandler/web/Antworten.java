package de.devcafe.tokenhandler.web;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

/** Fehlerantworten nach RFC 9457: nur Status und kurze Beschreibung, nie Werte aus der Anfrage oder Interna. */
public final class Antworten {

  /** Schreibt nichts mehr, wenn die Antwort schon abgeschickt ist. */
  public static void problem(HttpServletResponse antwort, HttpStatus status) throws IOException {
    if (antwort.isCommitted()) {
      return;
    }
    // Was die Anwendung schon in den Puffer geschrieben hat, gehört nicht zur Fehlerantwort.
    antwort.resetBuffer();
    antwort.setStatus(status.value());
    antwort.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
    var inhalt = "{\"title\":\"" + status.getReasonPhrase() + "\",\"status\":" + status.value() + "}";
    PrintWriter schreiber;
    try {
      schreiber = antwort.getWriter();
    } catch (IllegalStateException e) {
      // Die Anwendung hat schon den Strom geöffnet. Der Zeichensatz steht dann wie beim Writer im Content-Type.
      antwort.setCharacterEncoding(antwort.getCharacterEncoding());
      antwort.getOutputStream().write(inhalt.getBytes(StandardCharsets.US_ASCII));
      return;
    }
    schreiber.write(inhalt);
  }

  private Antworten() {}
}
