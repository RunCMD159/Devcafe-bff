package de.devcafe.tokenhandler.ablage;

import static de.devcafe.tokenhandler.ablage.Testdaten.INAKTIV;
import static de.devcafe.tokenhandler.ablage.Testdaten.REGELN;
import static org.assertj.core.api.Assertions.assertThat;

import de.devcafe.tokenhandler.Sitzung;
import de.devcafe.tokenhandler.SitzungsAblage;
import java.time.Duration;
import java.util.Optional;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Wettläufe zwischen Ablauf und Verlängerung. Eine Testablage schiebt parallele Ereignisse gezielt zwischen zwei
 * Zugriffe; die Uhr wird gestellt. So läuft jede Reihenfolge ohne Threads und ohne Warten immer gleich ab.
 */
class AblaufWettlaufTest {

  private final Testdaten.Stelluhr uhr = new Testdaten.Stelluhr();
  private final VerschraenkteAblage ablage = new VerschraenkteAblage(new SpeicherSitzungsAblage(REGELN, uhr));
  private final Sitzungen sitzungen = new Sitzungen(ablage, REGELN, uhr);

  private String neu() {
    return sitzungen.anlegen(Testdaten.client(), Testdaten.ID_TOKEN, Testdaten.NAME);
  }

  @Test
  @DisplayName("REQ-030: Eine parallel gerade verlängerte Session wird nicht aufgrund eines alten Stands gelöscht")
  void verlaengerungZwischenLesenUndEntscheiden() {
    var kennung = neu();
    uhr.vor(INAKTIV.minusMinutes(1));
    ablage.nachDemLesen = () -> {
      assertThat(sitzungen.lesen(kennung)).isPresent();
      uhr.vor(Duration.ofMinutes(1));
    };

    assertThat(sitzungen.lesen(kennung)).isPresent();
    assertThat(ablage.echt.lesen(kennung)).isPresent();
  }

  @Test
  @DisplayName("REQ-030: Läuft die Frist ab, bevor die Ablage ändert, verlängert das Lesen nichts mehr")
  void ablaufVorDerAenderungBeimLesen() {
    var kennung = neu();
    uhr.vor(INAKTIV.minusSeconds(1));
    ablage.vorDemAendern = () -> uhr.vor(Duration.ofSeconds(1));

    assertThat(sitzungen.lesen(kennung)).isEmpty();
    assertThat(ablage.echt.lesen(kennung)).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: Läuft die Frist ab, bevor die Ablage ändert, wird die Änderung nicht mehr ausgeführt")
  void ablaufVorDerAenderung() {
    var kennung = neu();
    uhr.vor(INAKTIV.minusSeconds(1));
    ablage.vorDemAendern = () -> uhr.vor(Duration.ofSeconds(1));
    var aufrufe = new int[1];

    assertThat(sitzungen.aendern(kennung, s -> {
      aufrufe[0]++;
      return s;
    })).isEmpty();
    assertThat(aufrufe[0]).isZero();
    assertThat(ablage.echt.lesen(kennung)).isEmpty();
  }

  /** Reicht alles durch und führt an einer Stelle einmalig ein paralleles Ereignis aus. */
  private static final class VerschraenkteAblage implements SitzungsAblage {
    private final SitzungsAblage echt;
    Runnable nachDemLesen;
    Runnable vorDemAendern;

    VerschraenkteAblage(SitzungsAblage echt) {
      this.echt = echt;
    }

    @Override
    public void anlegen(String kennung, Sitzung sitzung) {
      echt.anlegen(kennung, sitzung);
    }

    @Override
    public Optional<Sitzung> lesen(String kennung) {
      var stand = echt.lesen(kennung);
      var ereignis = nachDemLesen;
      nachDemLesen = null;
      if (ereignis != null) {
        ereignis.run();
      }
      return stand;
    }

    @Override
    public Optional<Sitzung> aendern(String kennung, UnaryOperator<Sitzung> aenderung) {
      var ereignis = vorDemAendern;
      vorDemAendern = null;
      if (ereignis != null) {
        ereignis.run();
      }
      return echt.aendern(kennung, aenderung);
    }

    @Override
    public Optional<Sitzung> loeschen(String kennung) {
      return echt.loeschen(kennung);
    }
  }
}
