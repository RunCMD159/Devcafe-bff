package de.devcafe.tokenhandler.ablage;

import de.devcafe.tokenhandler.Sitzung;
import de.devcafe.tokenhandler.SitzungsAblage;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;

/**
 * Mitgelieferte Ablage im Arbeitsspeicher: Nach einem Neustart sind alle Sessions weg, und mehrere Instanzen teilen sie
 * nicht.
 */
public class SpeicherSitzungsAblage implements SitzungsAblage {

  private final ConcurrentHashMap<String, Sitzung> sitzungen = new ConcurrentHashMap<>();
  private final Ablaufregeln regeln;
  private final Clock uhr;

  public SpeicherSitzungsAblage(Ablaufregeln regeln, Clock uhr) {
    this.regeln = regeln;
    this.uhr = uhr;
  }

  @Override
  public void anlegen(String kennung, Sitzung sitzung) {
    sitzungen.put(kennung, sitzung);
  }

  @Override
  public Optional<Sitzung> lesen(String kennung) {
    return Optional.ofNullable(sitzungen.get(kennung));
  }

  @Override
  public Optional<Sitzung> aendern(String kennung, UnaryOperator<Sitzung> aenderung) {
    // computeIfPresent sperrt den Eintrag: Ein gleichzeitiges Löschen wartet und gewinnt, und eine gelöschte Session
    // entsteht nicht neu. null würde den Eintrag entfernen und ist deshalb ein Fehler.
    return Optional.ofNullable(
        sitzungen.computeIfPresent(kennung, (k, alt) -> Objects.requireNonNull(aenderung.apply(alt))));
  }

  @Override
  public Optional<Sitzung> loeschen(String kennung) {
    return Optional.ofNullable(sitzungen.remove(kennung));
  }

  /** Entfernt abgelaufene Sessions, damit Tokens nicht länger als nötig im Speicher liegen. */
  public void aufraeumen() {
    var jetzt = uhr.instant();
    sitzungen.values().removeIf(s -> regeln.abgelaufen(s, jetzt));
  }
}
