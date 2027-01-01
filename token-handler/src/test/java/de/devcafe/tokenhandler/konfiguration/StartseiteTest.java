package de.devcafe.tokenhandler.konfiguration;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StartseiteTest {

  @ParameterizedTest
  @CsvSource({
      "https://app.example.com/bff/callback,https://app.example.com/",
      "https://app.example.com:8443/shop/bff/callback,https://app.example.com:8443/shop/"})
  @DisplayName("REQ-026: Ohne eigene Angabe ist die Rückkehradresse die Startseite neben dem Callback")
  void rueckkehradresse(String callback, String erwartet) {
    var einstellungen =
        new TokenHandlerEinstellungen(null, null, null, callback, null, null, null, null, null, null);

    assertThat(einstellungen.logoutRedirectUri()).isEqualTo(erwartet);
  }
}
