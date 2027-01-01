package de.devcafe.tokenhandler;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;

/**
 * Inhalt einer Session. Er liegt nur auf dem Server; der Browser kennt allein die zufällige Kennung (REQ-028, REQ-029).
 *
 * @param client Tokens des Benutzers, so wie Spring Security sie liefert. Er enthält auch die Client-Registrierung samt
 *     Client-Secret: Eine Ablage außerhalb des Arbeitsspeichers muss die Werte entsprechend schützen.
 * @param idToken Hinweis an den Identity Server beim Logout
 * @param anzeigename Name für die Oberfläche
 * @param erstellt Zeitpunkt des Logins, Beginn der Höchstdauer (REQ-030)
 * @param zuletztBenutzt letzte Anfrage, Beginn der Frist für Inaktivität (REQ-030)
 */
public record Sitzung(OAuth2AuthorizedClient client, String idToken, String anzeigename, Instant erstellt,
    Instant zuletztBenutzt) implements Serializable {

  @Serial
  private static final long serialVersionUID = 1L;

  public Sitzung {
    Objects.requireNonNull(client, "client");
    Objects.requireNonNull(idToken, "idToken");
    Objects.requireNonNull(anzeigename, "anzeigename");
    Objects.requireNonNull(erstellt, "erstellt");
    Objects.requireNonNull(zuletztBenutzt, "zuletztBenutzt");
  }

  // Der Standard eines Records gäbe Tokens und Namen aus, sobald jemand die Session protokolliert (NFR-016).
  @Override
  public String toString() {
    return "Sitzung[erstellt=" + erstellt + ", zuletztBenutzt=" + zuletztBenutzt + "]";
  }
}
