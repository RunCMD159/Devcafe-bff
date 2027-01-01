package de.devcafe.tokenhandler.ablage;

import static de.devcafe.tokenhandler.ablage.Testdaten.ID_TOKEN;
import static de.devcafe.tokenhandler.ablage.Testdaten.NAME;
import static de.devcafe.tokenhandler.ablage.Testdaten.REGELN;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.devcafe.tokenhandler.Sitzung;
import java.time.Duration;
import java.util.Base64;
import java.util.HashSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SitzungenTest {

  private final Testdaten.Stelluhr uhr = new Testdaten.Stelluhr();
  private final SpeicherSitzungsAblage ablage = new SpeicherSitzungsAblage(REGELN, uhr);
  private final Sitzungen sitzungen = new Sitzungen(ablage, REGELN, uhr);

  private String neu() {
    return sitzungen.anlegen(Testdaten.client(), ID_TOKEN, NAME);
  }

  @Test
  @DisplayName("REQ-028: Kennungen sind 256 Bit Zufall, je Anmeldung verschieden und enthalten kein Token")
  void kennungen() {
    var alle = new HashSet<String>();
    for (int i = 0; i < 1000; i++) {
      var kennung = neu();
      assertThat(Base64.getUrlDecoder().decode(kennung)).hasSize(32);
      assertThat(kennung).doesNotContain(Testdaten.ACCESS, Testdaten.REFRESH, ID_TOKEN);
      alle.add(kennung);
    }
    assertThat(alle).hasSize(1000);
  }

  @Test
  @DisplayName("REQ-028: Eine unbekannte oder fehlende Kennung ergibt keine Session")
  void unbekannt() {
    neu();
    assertThat(sitzungen.lesen("erfunden")).isEmpty();
    assertThat(sitzungen.lesen(null)).isEmpty();
    assertThat(sitzungen.aendern("erfunden", s -> s)).isEmpty();
    assertThat(sitzungen.aendern(null, s -> s)).isEmpty();
    assertThat(sitzungen.loeschen("erfunden")).isEmpty();
    assertThat(sitzungen.loeschen(null)).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: Nach 30 Minuten ohne Anfrage ist die Session beendet und entfernt")
  void inaktiv() {
    var kennung = neu();
    uhr.vor(Duration.ofMinutes(30));
    assertThat(sitzungen.lesen(kennung)).isEmpty();
    assertThat(ablage.lesen(kennung)).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: Lesen zählt als Aktivität und verschiebt die Frist der Inaktivität")
  void lesenIstAktivitaet() {
    var kennung = neu();
    for (int i = 0; i < 3; i++) {
      uhr.vor(Duration.ofMinutes(29));
      assertThat(sitzungen.lesen(kennung)).isPresent();
    }
    assertThat(sitzungen.lesen(kennung).orElseThrow().zuletztBenutzt()).isEqualTo(uhr.instant());
  }

  @Test
  @DisplayName("REQ-030: Acht Stunden nach dem Login ist die Session trotz Aktivität beendet")
  void hoechstdauer() {
    var kennung = neu();
    for (int i = 0; i < 23; i++) {
      uhr.vor(Duration.ofMinutes(20));
      assertThat(sitzungen.lesen(kennung)).isPresent();
    }
    uhr.vor(Duration.ofMinutes(20));
    assertThat(sitzungen.lesen(kennung)).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: Eine abgelaufene Session lässt sich nicht mehr ändern")
  void abgelaufenNichtAenderbar() {
    var kennung = neu();
    uhr.vor(Duration.ofMinutes(30));
    var aufrufe = new int[1];
    assertThat(sitzungen.aendern(kennung, s -> {
      aufrufe[0]++;
      return s;
    })).isEmpty();
    assertThat(aufrufe[0]).isZero();
    assertThat(ablage.lesen(kennung)).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: Eine Änderung verlängert weder die Höchstdauer noch die Frist der Inaktivität")
  void aenderungVerlaengertNicht() {
    var kennung = neu();
    var vorher = ablage.lesen(kennung).orElseThrow();
    uhr.vor(Duration.ofMinutes(10));
    var nachher = sitzungen.aendern(kennung,
        s -> new Sitzung(s.client(), s.idToken(), "Neu", uhr.instant(), uhr.instant())).orElseThrow();
    assertThat(nachher.anzeigename()).isEqualTo("Neu");
    assertThat(nachher.erstellt()).isEqualTo(vorher.erstellt());
    assertThat(nachher.zuletztBenutzt()).isEqualTo(vorher.zuletztBenutzt());
    assertThat(ablage.lesen(kennung)).contains(nachher);
  }

  @Test
  @DisplayName("REQ-030: Löschen liefert den entfernten Stand, danach ist die Session unbekannt")
  void loeschen() {
    var kennung = neu();
    assertThat(sitzungen.loeschen(kennung)).map(Sitzung::anzeigename).contains(NAME);
    assertThat(sitzungen.lesen(kennung)).isEmpty();
    assertThat(sitzungen.aendern(kennung, s -> s)).isEmpty();
    assertThat(sitzungen.lesen(kennung)).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: Das Aufräumen entfernt nur abgelaufene Sessions")
  void aufraeumen() {
    var alt = neu();
    uhr.vor(Duration.ofMinutes(20));
    var frisch = neu();
    uhr.vor(Duration.ofMinutes(10));
    ablage.aufraeumen();
    assertThat(ablage.lesen(alt)).isEmpty();
    assertThat(ablage.lesen(frisch)).isPresent();
  }

  @Test
  @DisplayName("REQ-047: Liefert eine Änderung nichts, bleibt die Session erhalten")
  void aenderungOhneErgebnis() {
    var kennung = neu();
    assertThatThrownBy(() -> ablage.aendern(kennung, s -> null)).isInstanceOf(NullPointerException.class);
    assertThat(ablage.lesen(kennung)).isPresent();
  }

  @Test
  @DisplayName("REQ-028: Die Textdarstellung einer Session verrät weder Token noch Name noch Secret")
  void textdarstellung() {
    var text = ablage.lesen(neu()).orElseThrow().toString();
    assertThat(text).doesNotContain(Testdaten.ACCESS, Testdaten.REFRESH, ID_TOKEN, NAME, Testdaten.SECRET);
  }
}
