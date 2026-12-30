package de.devcafe.bestellapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;

/** Über den Aussteller kommen die Signaturschlüssel: Ohne HTTPS ließen sie sich unterwegs austauschen. */
class AusstellerAdresseTest {

  @ParameterizedTest
  @ValueSource(strings = {
      "https://login.example.com/realms/devcafe",
      "HTTPS://login.example.com:8443/realms/devcafe",
      "http://127.0.0.1:8080/realms/devcafe",
      "http://[::1]:8080/realms/devcafe",
      "http://localhost/realms/devcafe"})
  @DisplayName("REQ-037: HTTPS, und HTTP nur zum eigenen Rechner, wird angenommen")
  void angenommen(String aussteller) {
    assertThatCode(() -> new SicherheitsKonfiguration().jwtDecoder(aussteller)).doesNotThrowAnyException();
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "",
      "   ",
      "login.example.com/realms/devcafe",
      "//login.example.com/realms/devcafe",
      "https:login.example.com",
      "https:///realms/devcafe",
      "https://a b/realms/devcafe",
      "ftp://127.0.0.1/realms/devcafe",
      "http://login.example.com/realms/devcafe",
      "http://127.0.0.2/realms/devcafe",
      "http://0.0.0.0/realms/devcafe",
      "http://127.0.0.1@evil.example/realms/devcafe",
      "http://evil.example@127.0.0.1/realms/devcafe",
      "https://geheim@login.example.com/realms/devcafe",
      "http://localhost.evil.example/realms/devcafe",
      "http://127.0.0.1.evil.example/realms/devcafe"})
  @DisplayName("REQ-037: Fehlender, fehlerhafter oder ungeschützter Aussteller bricht den Start ab, ohne den Wert zu nennen")
  void abgelehnt(String aussteller) {
    assertThatThrownBy(() -> new SicherheitsKonfiguration().jwtDecoder(aussteller))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage(SicherheitsKonfiguration.AUSSTELLER_UNGUELTIG)
        .hasNoCause();
  }

  @Test
  @DisplayName("REQ-037: Die Anwendung startet nicht mit HTTP zu einem fremden Rechner")
  void startBrichtAb() {
    assertThatThrownBy(() -> SpringApplication.run(BestellApiAnwendung.class,
            "--server.port=0", "--bestell-api.issuer=http://boese.example/realms/devcafe"))
        .hasRootCauseMessage(SicherheitsKonfiguration.AUSSTELLER_UNGUELTIG);
    assertThat(SicherheitsKonfiguration.AUSSTELLER_UNGUELTIG).contains("bestell-api.issuer").doesNotContain("boese");
  }
}
