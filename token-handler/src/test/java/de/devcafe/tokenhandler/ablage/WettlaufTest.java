package de.devcafe.tokenhandler.ablage;

import static de.devcafe.tokenhandler.ablage.Testdaten.REGELN;
import static org.assertj.core.api.Assertions.assertThat;

import de.devcafe.tokenhandler.Sitzung;
import java.util.Optional;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Löschen gewinnt immer: Ein gleichzeitiger Refresh darf eine abgemeldete Session nicht wiederbeleben (ADR 0002). */
@Timeout(10)
class WettlaufTest {

  private final Testdaten.Stelluhr uhr = new Testdaten.Stelluhr();
  private final SpeicherSitzungsAblage ablage = new SpeicherSitzungsAblage(REGELN, uhr);
  private final Sitzungen sitzungen = new Sitzungen(ablage, REGELN, uhr);

  private String neu() {
    return sitzungen.anlegen(Testdaten.client(), Testdaten.ID_TOKEN, Testdaten.NAME);
  }

  private static Sitzung umbenannt(Sitzung s) {
    return new Sitzung(s.client(), s.idToken(), "geändert", s.erstellt(), s.zuletztBenutzt());
  }

  @Test
  @DisplayName("REQ-030: Ein Löschen während einer Änderung entfernt auch deren Ergebnis")
  void loeschenWaehrendAenderung() throws Exception {
    var kennung = neu();
    var entfernt = new AtomicReference<Optional<Sitzung>>();
    var loescher = new Thread(() -> entfernt.set(sitzungen.loeschen(kennung)));
    sitzungen.aendern(kennung, s -> {
      loescher.start();
      // Weiter erst, wenn das Löschen an der Sperre wartet (oder, falls es keine gäbe, schon fertig ist).
      while (loescher.getState() != Thread.State.BLOCKED && loescher.getState() != Thread.State.TERMINATED) {
        Thread.onSpinWait();
      }
      return umbenannt(s);
    });
    loescher.join();
    assertThat(entfernt.get()).map(Sitzung::anzeigename).contains("geändert");
    assertThat(ablage.lesen(kennung)).isEmpty();
  }

  @RepeatedTest(200)
  @DisplayName("REQ-030: Gleichzeitiges Ändern und Löschen lässt die Session nie zurück")
  void aendernGegenLoeschen() throws Exception {
    wettlauf(kennung -> sitzungen.aendern(kennung, WettlaufTest::umbenannt));
  }

  @RepeatedTest(200)
  @DisplayName("REQ-030: Gleichzeitiges Lesen und Löschen lässt die Session nie zurück")
  void lesenGegenLoeschen() throws Exception {
    wettlauf(sitzungen::lesen);
  }

  private interface Zugriff {
    void auf(String kennung);
  }

  private void wettlauf(Zugriff zugriff) throws Exception {
    var kennung = neu();
    var start = new CyclicBarrier(2);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var a = pool.submit(() -> {
        start.await();
        zugriff.auf(kennung);
        return null;
      });
      var b = pool.submit(() -> {
        start.await();
        sitzungen.loeschen(kennung);
        return null;
      });
      a.get(5, TimeUnit.SECONDS);
      b.get(5, TimeUnit.SECONDS);
    }
    assertThat(ablage.lesen(kennung)).isEmpty();
  }
}
