package de.devcafe.tokenhandler.testserver;

/**
 * Dauerhafte Störung eines Endpunkts, gültig bis {@link TestIdentityServer#entstoere} oder
 * {@link TestIdentityServer#zuruecksetzen}. Hängen und Verzögern übernimmt {@link TestIdentityServer#halteAn}.
 */
public final class Stoerung {

  enum Art {
    ABLEHNUNG,
    SERVERFEHLER,
    ABBRUCH
  }

  final Art art;
  final String fehlercode;
  final int status;

  private Stoerung(Art art, String fehlercode, int status) {
    this.art = art;
    this.fehlercode = fehlercode;
    this.status = status;
  }

  /**
   * OAuth-Fehlerantwort: am Autorisierungs-Endpunkt eine Rückleitung mit {@code error}, sonst 400 (bei
   * {@code invalid_client} 401) mit JSON.
   */
  public static Stoerung ablehnung(String fehlercode) {
    return new Stoerung(Art.ABLEHNUNG, fehlercode, "invalid_client".equals(fehlercode) ? 401 : 400);
  }

  /** Antwort mit 5xx ohne Inhalt. */
  public static Stoerung serverfehler(int status) {
    if (status < 500 || status > 599) {
      throw new IllegalArgumentException("Serverfehler müssen zwischen 500 und 599 liegen");
    }
    return new Stoerung(Art.SERVERFEHLER, null, status);
  }

  /** Verbindung ohne jede Antwort schließen. */
  public static Stoerung verbindungsabbruch() {
    return new Stoerung(Art.ABBRUCH, null, 0);
  }
}
