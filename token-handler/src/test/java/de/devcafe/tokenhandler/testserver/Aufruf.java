package de.devcafe.tokenhandler.testserver;

/**
 * Ein beantworteter Aufruf, für Zusicherungen. Enthält bewusst keine Tokens, Codes oder Geheimnisse, damit nichts davon
 * in Testausgaben gerät (NFR-016).
 *
 * @param grantTyp {@code grant_type} am Token-Endpunkt, sonst {@code null}
 * @param nachweis wie sich der Client am Token- oder Widerrufs-Endpunkt ausgewiesen hat
 * @param refreshTokenNummer laufende Nummer (ab 1) des vorgelegten Refresh Token, {@code null} wenn keins oder unbekannt
 * @param status HTTP-Status, 0 wenn die Verbindung ohne Antwort endete
 * @param fehler OAuth-Fehlercode oder {@code null}
 */
public record Aufruf(Endpunkt endpunkt, String grantTyp, ClientNachweis nachweis, Integer refreshTokenNummer,
    int status, String fehler) {

  public enum ClientNachweis {
    KEINER,
    BASIC,
    FORMULAR
  }
}
