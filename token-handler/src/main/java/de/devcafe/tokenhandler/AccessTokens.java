package de.devcafe.tokenhandler;

import org.springframework.security.oauth2.core.OAuth2AccessToken;

/**
 * Liefert das Access Token zur Session der laufenden Anfrage, etwa für ein Gateway, das es weiterreicht. Die Library
 * stellt die Bean bereit. Erneuert wird nur, wenn eine Anwendung hier nachfragt (REQ-038).
 *
 * <p>Aufzurufen im Thread der Anfrage, hinter der Filterkette der Library. Die beiden Ausnahmen braucht die Anwendung
 * nicht zu behandeln: Aus einem Controller oder einer {@code RouterFunction} beantwortet die Library sie selbst, vor
 * jedem {@code @ExceptionHandler} der Anwendung.
 */
public interface AccessTokens {

  /**
   * @return ein Access Token mit mehr als 10 Sekunden Restlaufzeit
   * @throws SitzungBeendet wenn es keine Session (mehr) gibt; Antwort 401
   * @throws AccessTokenNichtVerfuegbar wenn gerade nicht erneuert werden kann; Antwort 503, die Session bleibt
   */
  OAuth2AccessToken gueltiges();
}
