package de.devcafe.tokenhandler.web;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.firewall.RequestRejectedException;
import org.springframework.security.web.firewall.RequestRejectedHandler;

/**
 * Antwort, wenn die Firewall von Spring Security eine Anfrage ablehnt, etwa wegen kodierter Punkte, {@code ;} oder
 * {@code //} im Pfad. Sie tut das vor jeder anderen Prüfung; solche Pfade sind kein Ziel, also 404 (REQ-035).
 */
public class UnzulaessigeAnfrage implements RequestRejectedHandler {

  private static final Logger LOG = LoggerFactory.getLogger(UnzulaessigeAnfrage.class);

  @Override
  public void handle(HttpServletRequest anfrage, HttpServletResponse antwort, RequestRejectedException grund)
      throws IOException {
    // Ohne die Ausnahme: Ihre Meldung enthält Teile der Anfrage (NFR-016).
    LOG.warn("Anfrage mit unzulässigem Pfad oder Header abgewiesen.");
    if (!antwort.isCommitted()) {
      // Die Filterkette läuft hier nicht, also auch nicht deren Header (NFR-015).
      antwort.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
      Antworten.problem(antwort, HttpStatus.NOT_FOUND);
    }
  }
}
