package de.devcafe.tokenhandler.ablage;

import de.devcafe.tokenhandler.Sitzung;
import de.devcafe.tokenhandler.SitzungsAblage;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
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

  /** Die Zeit der Library, nach der sie jeden Ablauf beurteilt. */
  public Instant jetzt() {
    return uhr.instant();
  }

  /**
   * Legt nach einem Login eine Session an. Die Kennung ist immer neu; eine vom Browser mitgebrachte wird nie
   * übernommen (REQ-026, REQ-028).
   */
  public String anlegen(OAuth2AuthorizedClient client, String idToken, String anzeigename) {
    var kennung = Kennungen.neu();
    var jetzt = uhr.instant();
    try {
      ablage.anlegen(kennung, new Sitzung(client, idToken, anzeigename, jetzt, jetzt));
    } catch (RuntimeException e) {
      // Eine eigene Ablage kann gespeichert haben, bevor sie scheiterte: keine Session ohne Besitzer zurücklassen.
      entfernen(kennung);
      throw e;
    }
    return kennung;
  }

  /** Liest die Session einer Anfrage. Jedes Lesen zählt als Aktivität (REQ-030). */
  public Optional<Sitzung> lesen(String kennung) {
    return lesen(kennung, true);
  }

  /**
   * Wie {@link #lesen(String)}. Eine Anfrage, die abgewiesen wird, verlängert die Frist der Inaktivität nicht.
   *
   * @param alsAktivitaet ob die Anfrage als Benutzung zählt
   */
  public Optional<Sitzung> lesen(String kennung, boolean alsAktivitaet) {
    // Unbekannte Kennungen lösen keinen schreibenden Zugriff aus. Über den Ablauf entscheidet erst geprueft().
    if (kennung == null || ablage.lesen(kennung).isEmpty()) {
      return Optional.empty();
    }
    return geprueft(kennung, (alt, jetzt) -> alsAktivitaet ? benutzt(alt, jetzt) : alt);
  }

  /**
   * Ändert eine Session, nur wenn sie noch existiert und nicht abgelaufen ist. Die Zeitpunkte bleiben, damit keine
   * Änderung eine Grenze verschiebt. Für die Funktion gelten die Regeln aus {@link SitzungsAblage#aendern}.
   */
  public Optional<Sitzung> aendern(String kennung, UnaryOperator<Sitzung> aenderung) {
    if (kennung == null) {
      return Optional.empty();
    }
    return geprueft(kennung, (alt, jetzt) -> {
      var neu = aenderung.apply(alt);
      return new Sitzung(neu.client(), neu.idToken(), neu.anzeigename(), alt.erstellt(), alt.zuletztBenutzt());
    });
  }

  private Optional<Sitzung> geprueft(String kennung, BiFunction<Sitzung, Instant, Sitzung> schritt) {
    var abgelaufen = new AtomicBoolean();
    // Uhr lesen und entscheiden innerhalb von aendern, also am aktuellen Stand und atomar: Ein vorher gelesener Stand
    // oder Zeitpunkt könnte eine parallel verlängerte Session löschen oder eine abgelaufene verlängern.
    var ergebnis = ablage.aendern(kennung, alt -> {
      var jetzt = uhr.instant();
      // Bei jeder Ausführung neu setzen: Die Ablage darf die Funktion wiederholen.
      abgelaufen.set(regeln.abgelaufen(alt, jetzt));
      return abgelaufen.get() ? alt : schritt.apply(alt, jetzt);
    });
    if (abgelaufen.get()) {
      // Getrennt löschen ist hier sicher: Die Zeit läuft nicht zurück, also verlängert diese Session niemand mehr.
      ablage.loeschen(kennung);
      return Optional.empty();
    }
    return ergebnis;
  }

  /** Beendet eine Session und liefert ihren letzten Stand, auch wenn sie abgelaufen war (für den Widerruf). */
  public Optional<Sitzung> loeschen(String kennung) {
    return kennung == null ? Optional.empty() : ablage.loeschen(kennung);
  }

  /** Löscht, so weit es geht: für das Aufräumen nach einem Fehler, der selbst gemeldet wird. */
  public void entfernen(String kennung) {
    try {
      loeschen(kennung);
    } catch (RuntimeException e) {
      // Ohne Eintrag und Meldung: Der Aufrufer protokolliert den ersten Fehler, und dieser Text könnte Werte nennen.
    }
  }

  private static Sitzung benutzt(Sitzung s, Instant jetzt) {
    return jetzt.isAfter(s.zuletztBenutzt())
        ? new Sitzung(s.client(), s.idToken(), s.anzeigename(), s.erstellt(), jetzt)
        : s;
  }
}
