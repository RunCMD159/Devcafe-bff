package de.devcafe.tokenhandler.ablage;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Set;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

/** Erfundene Werte für die Tests; die Uhr lässt sich vorstellen, statt zu warten. */
final class Testdaten {

  static final String ACCESS = "geheimes-access-token";
  static final String REFRESH = "geheimes-refresh-token";
  static final String ID_TOKEN = "geheimes-id-token";
  static final String SECRET = "geheimes-client-secret";
  static final String NAME = "Erika Erfunden";
  static final Duration INAKTIV = Duration.ofMinutes(30);
  static final Duration HOECHSTENS = Duration.ofHours(8);
  static final Ablaufregeln REGELN = new Ablaufregeln(INAKTIV, HOECHSTENS);

  static final class Stelluhr extends Clock {
    private volatile Instant jetzt = Instant.parse("2026-12-30T08:00:00Z");

    void vor(Duration dauer) {
      jetzt = jetzt.plus(dauer);
    }

    @Override
    public Instant instant() {
      return jetzt;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }
  }

  static OAuth2AuthorizedClient client() {
    var registrierung = ClientRegistration.withRegistrationId("test")
        .clientId("kunde")
        .clientSecret(SECRET)
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri("https://app.example.com/bff/callback")
        .authorizationUri("https://login.example.com/auth")
        .tokenUri("https://login.example.com/token")
        .build();
    var jetzt = Instant.parse("2026-12-30T08:00:00Z");
    return new OAuth2AuthorizedClient(registrierung, "erika",
        new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, ACCESS, jetzt, jetzt.plusSeconds(60),
            Set.of("openid")),
        new OAuth2RefreshToken(REFRESH, jetzt));
  }

  static OAuth2AuthorizationRequest anfrage(String state) {
    return OAuth2AuthorizationRequest.authorizationCode()
        .authorizationUri("https://login.example.com/auth")
        .clientId("kunde")
        .state(state)
        .build();
  }

  private Testdaten() {}
}
