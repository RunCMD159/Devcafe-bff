package de.devcafe.tokenhandler.web;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /bff/user}: nur der Anzeigename, keine Kennung und keine Ansprüche aus Tokens (REQ-031). */
@RestController
public class BenutzerController {

  record Benutzer(String anzeigename) {}

  @GetMapping("/bff/user")
  Benutzer benutzer(SitzungsAnmeldung anmeldung) {
    return new Benutzer(anmeldung.sitzung().anzeigename());
  }
}
