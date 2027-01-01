package de.devcafe.tokenhandler.ablage;

import static de.devcafe.tokenhandler.ablage.Testdaten.anfrage;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class OffeneLoginsTest {

  private final Testdaten.Stelluhr uhr = new Testdaten.Stelluhr();
  private final OffeneLogins logins = new OffeneLogins(uhr, Duration.ofMinutes(10), 3);

  @Test
  @DisplayName("REQ-028: Die Kennung eines offenen Logins ist 256 Bit Zufall und enthält keinen state")
  void kennung() {
    var kennung = logins.anlegen(anfrage("state-1"));
    assertThat(Base64.getUrlDecoder().decode(kennung)).hasSize(32);
    assertThat(kennung).isNotEqualTo(logins.anlegen(anfrage("state-1"))).doesNotContain("state-1");
  }

  @Test
  @DisplayName("REQ-028: Ein offener Login braucht Kennung und passenden state und gilt nur einmal")
  void einmalig() {
    var kennung = logins.anlegen(anfrage("state-1"));
    assertThat(logins.entnehmen(kennung, "falsch")).isEmpty();
    assertThat(logins.entnehmen(kennung, null)).isEmpty();
    assertThat(logins.entnehmen("falsch", "state-1")).isEmpty();
    assertThat(logins.entnehmen(null, "state-1")).isEmpty();
    assertThat(logins.lesen(kennung, "state-1")).isPresent();
    assertThat(logins.entnehmen(kennung, "state-1")).isPresent();
    assertThat(logins.entnehmen(kennung, "state-1")).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: Ein offener Login verfällt nach 10 Minuten")
  void verfaellt() {
    var kennung = logins.anlegen(anfrage("s"));
    uhr.vor(Duration.ofMinutes(10).minusSeconds(1));
    assertThat(logins.lesen(kennung, "s")).isPresent();
    uhr.vor(Duration.ofSeconds(1));
    assertThat(logins.lesen(kennung, "s")).isEmpty();
    assertThat(logins.entnehmen(kennung, "s")).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: Die Zahl offener Logins ist begrenzt, der älteste fällt zuerst heraus")
  void begrenzt() {
    var erster = logins.anlegen(anfrage("1"));
    var zweiter = logins.anlegen(anfrage("2"));
    logins.anlegen(anfrage("3"));
    logins.anlegen(anfrage("4"));
    assertThat(logins.anzahl()).isEqualTo(3);
    assertThat(logins.lesen(erster, "1")).isEmpty();
    assertThat(logins.lesen(zweiter, "2")).isPresent();
  }

  @Test
  @DisplayName("REQ-030: Das Aufräumen entfernt abgelaufene offene Logins ohne Anfrage")
  void aufraeumen() {
    logins.anlegen(anfrage("alt"));
    uhr.vor(Duration.ofMinutes(5));
    logins.anlegen(anfrage("neu"));
    uhr.vor(Duration.ofMinutes(5));
    logins.aufraeumen();
    assertThat(logins.anzahl()).isEqualTo(1);
  }

  @Test
  @DisplayName("REQ-030: Das Aufräumen läuft regelmäßig, auch nach einem Fehler, und endet beim Schließen")
  void regelmaessig() throws Exception {
    var laeufe = new CountDownLatch(3);
    var aufraeumer = new Aufraeumer(Duration.ofMillis(5), () -> {
      laeufe.countDown();
      throw new IllegalStateException("Fehler in der Ablage");
    });
    try (aufraeumer) {
      assertThat(laeufe.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(aufraeumer.beendet()).isFalse();
    }
    assertThat(aufraeumer.beendet()).isTrue();
  }
}
