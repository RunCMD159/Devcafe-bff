package de.devcafe.tokenhandler.ablage;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

/**
 * Begonnene, noch nicht abgeschlossene Logins, gebunden an das Cookie {@code __Host-login} (REQ-025, REQ-027). state,
 * Nonce und PKCE-Verifier bleiben auf dem Server. Sie sind weder Session noch Token und liegen immer im Speicher.
 */
public class OffeneLogins {

  private record Eintrag(OAuth2AuthorizationRequest anfrage, Instant bis) {}

  private final Clock uhr;
  private final Duration gueltigkeit;
  private final Map<String, Eintrag> offene;

  public OffeneLogins(Clock uhr, Duration gueltigkeit, int hoechstzahl) {
    this.uhr = uhr;
    this.gueltigkeit = gueltigkeit;
    // Begrenzt: Jeder Login-Start belegt Speicher, auch ohne Anmeldung (NFR-014). Der älteste fällt zuerst heraus.
    this.offene = new LinkedHashMap<>() {
      @Override
      protected boolean removeEldestEntry(Map.Entry<String, Eintrag> aeltester) {
        return size() > hoechstzahl;
      }
    };
  }

  /** Merkt sich einen begonnenen Login und liefert die Kennung für das Cookie. */
  public synchronized String anlegen(OAuth2AuthorizationRequest anfrage) {
    var kennung = Kennungen.neu();
    offene.put(kennung, new Eintrag(anfrage, uhr.instant().plus(gueltigkeit)));
    return kennung;
  }

  // Nur Kennung und state zusammen: So erzeugt eine untergeschobene Antwort am Callback keine Session.
  public synchronized Optional<OAuth2AuthorizationRequest> lesen(String kennung, String state) {
    var eintrag = offene.get(kennung);
    if (eintrag == null || !uhr.instant().isBefore(eintrag.bis()) || !eintrag.anfrage().getState().equals(state)) {
      return Optional.empty();
    }
    return Optional.of(eintrag.anfrage());
  }

  /** Wie {@link #lesen}, aber nur einmal möglich: Prüfen und Entfernen geschehen unter derselben Sperre. */
  public synchronized Optional<OAuth2AuthorizationRequest> entnehmen(String kennung, String state) {
    var anfrage = lesen(kennung, state);
    anfrage.ifPresent(a -> offene.remove(kennung));
    return anfrage;
  }

  public synchronized void aufraeumen() {
    var jetzt = uhr.instant();
    offene.values().removeIf(e -> !jetzt.isBefore(e.bis()));
  }

  synchronized int anzahl() {
    return offene.size();
  }
}
