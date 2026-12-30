package de.devcafe.tokenhandler.ablage;

import de.devcafe.tokenhandler.Sitzung;
import de.devcafe.tokenhandler.SitzungsAblage;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.function.UnaryOperator;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;

/**
 * Einziger Zugang der Library zu den Sessions. Er setzt den Ablauf über jeder Ablage durch, auch über einer eigenen der
 * Anwendung (REQ-030, REQ-047): Eine abgelaufene Session verhält sich wie keine und wird dabei gelöscht.
 */
public class Sitzungen {

  private final SitzungsAblage ablage;
  private final Ablaufregeln regeln;
  private final Clock uhr;

  public Sitzungen(SitzungsAblage ablage, Ablaufregeln regeln, Clock uhr) {
    this.ablage = ablage;
    this.regeln = regeln;
    this.uhr = uhr;
  }

  /**
   * Legt nach einem Login eine Session an. Die Kennung ist immer neu; eine vom Browser mitgebrachte wird nie
   * übernommen (REQ-026, REQ-028).
   */
  public String anlegen(OAuth2AuthorizedClient client, String idToken, String anzeigename) {
    var kennung = Kennungen.neu();
    var jetzt = uhr.instant();
    ablage.anlegen(kennung, new Sitzung(client, idToken, anzeigename, jetzt, jetzt));
    return kennung;
  }

  /** Liest die Session einer Anfrage. Jedes Lesen zählt als Aktivität (REQ-030). */
  public Optional<Sitzung> lesen(String kennung) {
    if (kennung == null) {
      return Optional.empty();
    }
    var vorhanden = ablage.lesen(kennung);
    if (vorhanden.isEmpty()) {
      return Optional.empty();
    }
    var jetzt = uhr.instant();
    if (regeln.abgelaufen(vorhanden.get(), jetzt)) {
      ablage.loeschen(kennung);
      return Optional.empty();
    }
    // Über aendern, nicht über anlegen: Wurde die Session inzwischen gelöscht, bleibt sie gelöscht.
    return ablage.aendern(kennung, s -> benutzt(s, jetzt));
  }

  /**
   * Ändert eine Session, nur wenn sie noch existiert und nicht abgelaufen ist. Die Zeitpunkte bleiben, damit keine
   * Änderung eine Grenze verschiebt. Für die Funktion gelten die Regeln aus {@link SitzungsAblage#aendern}.
   */
  public Optional<Sitzung> aendern(String kennung, UnaryOperator<Sitzung> aenderung) {
    if (kennung == null) {
      return Optional.empty();
    }
    var jetzt = uhr.instant();
    var ergebnis = ablage.aendern(kennung, alt -> {
      if (regeln.abgelaufen(alt, jetzt)) {
        return alt;
      }
      var neu = aenderung.apply(alt);
      return new Sitzung(neu.client(), neu.idToken(), neu.anzeigename(), alt.erstellt(), alt.zuletztBenutzt());
    });
    if (ergebnis.isPresent() && regeln.abgelaufen(ergebnis.get(), jetzt)) {
      ablage.loeschen(kennung);
      return Optional.empty();
    }
    return ergebnis;
  }

  /** Beendet eine Session und liefert ihren letzten Stand, auch wenn sie abgelaufen war (für den Widerruf). */
  public Optional<Sitzung> loeschen(String kennung) {
    return kennung == null ? Optional.empty() : ablage.loeschen(kennung);
  }

  private static Sitzung benutzt(Sitzung s, Instant jetzt) {
    return jetzt.isAfter(s.zuletztBenutzt())
        ? new Sitzung(s.client(), s.idToken(), s.anzeigename(), s.erstellt(), jetzt)
        : s;
  }
}
