package de.devcafe.tokenhandler.anmeldung;

/**
 * Der Identity Server antwortet nicht oder mit unbrauchbaren Angaben. Die Meldung ist ein fester Text und darf in ein
 * Log; eine Ursache wird nicht angehängt, weil deren Meldung Teile der Antwort enthalten kann (NFR-016).
 */
public class IdentityServerNichtErreichbar extends RuntimeException {

  private static final long serialVersionUID = 1L;

  IdentityServerNichtErreichbar(String meldung) {
    super(meldung);
  }
}
