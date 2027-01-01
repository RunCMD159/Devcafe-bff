package de.devcafe.tokenhandler.testserver;

import java.net.URI;
import java.util.concurrent.CountDownLatch;

/**
 * Dauerhafte Störung eines Endpunkts, gültig bis {@link TestIdentityServer#entstoere} oder
 * {@link TestIdentityServer#zuruecksetzen}. Hängen und Verzögern übernimmt {@link TestIdentityServer#halteAn}.
 */
public final class Stoerung {

  enum Art {
    ABLEHNUNG,
    SERVERFEHLER,
    ABBRUCH,
    ANTWORT,
    WEITERLEITUNG,
    ABBRUCH_NACH_KOPF,
    TROEPFELN
  }

  final Art art;
  final String fehlercode;
  final int status;

  /** Inhalt bei {@code ANTWORT}, Ziel bei {@code WEITERLEITUNG}. */
  String inhalt;

  /** Beendet das Tröpfeln. */
  final CountDownLatch ende = new CountDownLatch(1);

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

  /** Beliebige Antwort mit JSON-Inhalt, etwa eine unbrauchbare mit 200. */
  public static Stoerung antwort(int status, String inhalt) {
    var stoerung = new Stoerung(Art.ANTWORT, null, status);
    stoerung.inhalt = inhalt;
    return stoerung;
  }

  /** Weiterleitung mit 302 an das Ziel. */
  public static Stoerung weiterleitung(URI ziel) {
    var stoerung = new Stoerung(Art.WEITERLEITUNG, null, 302);
    stoerung.inhalt = ziel.toString();
    return stoerung;
  }

  /** Status und Header kommen an, dann endet die Verbindung mitten im Inhalt. */
  public static Stoerung abbruchNachKopf() {
    return new Stoerung(Art.ABBRUCH_NACH_KOPF, null, 200);
  }

  /** Status und Header kommen an, danach tröpfelt der Inhalt ohne Ende: alle 100 ms ein Zeichen. */
  public static Stoerung troepfeln() {
    return new Stoerung(Art.TROEPFELN, null, 200);
  }
}
