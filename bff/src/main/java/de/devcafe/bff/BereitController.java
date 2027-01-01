package de.devcafe.bff;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Bereitschaft für die Prüfung des Containers; von außen nicht erreichbar. */
@RestController
class BereitController {

  @GetMapping("/intern/bereit")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void bereit() {
    // Antwortet, sobald der Server Anfragen annimmt.
  }
}
