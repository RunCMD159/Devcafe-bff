package de.devcafe.bestellapi;

import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Erfundene, feste Bestellungen (REQ-032, REQ-050). */
@RestController
class BestellungenController {

  record Bestellung(String nummer, String artikel, int menge) {}

  private static final List<Bestellung> BESTELLUNGEN = List.of(
      new Bestellung("B-1001", "Espressobohnen 1 kg", 2),
      new Bestellung("B-1002", "Filterpapier", 5),
      new Bestellung("B-1003", "Keramiktasse", 4));

  @GetMapping("/api/bestellungen")
  List<Bestellung> bestellungen() {
    return BESTELLUNGEN;
  }

  @GetMapping("/intern/bereit")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void bereit() {
    // Antwortet, sobald der Server Anfragen annimmt.
  }
}
