package de.devcafe.tokenhandler.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StartPageTest {

  @ParameterizedTest
  @CsvSource({
      "https://app.example.com/bff/callback,https://app.example.com/",
      "https://app.example.com:8443/shop/bff/callback,https://app.example.com:8443/shop/"})
  @DisplayName("REQ-026: Without an own value the return address is the start page next to the callback")
  void returnAddress(String callback, String expected) {
    var properties =
        new TokenHandlerProperties(null, null, null, callback, null, null, null, null, null, null);

    assertThat(properties.logoutRedirectUri()).isEqualTo(expected);
  }
}
