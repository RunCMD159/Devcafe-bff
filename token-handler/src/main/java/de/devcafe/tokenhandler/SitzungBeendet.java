package de.devcafe.tokenhandler;

/** Es gibt keine Session (mehr), die Anfrage ist nicht angemeldet. Ohne Ursache und ohne Werte (NFR-016). */
public class SitzungBeendet extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final boolean cookieLoeschen;

  /**
   * @param cookieLoeschen nur wenn die Library die Session gerade selbst beendet hat. War sie schon weg, etwa durch
   *     einen neuen Login, träfe das Löschen sonst dessen neues Cookie.
   */
  public SitzungBeendet(boolean cookieLoeschen) {
    super("Keine gültige Session");
    this.cookieLoeschen = cookieLoeschen;
  }

  public boolean cookieLoeschen() {
    return cookieLoeschen;
  }
}
