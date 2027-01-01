package de.devcafe.tokenhandler.store;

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

/** Made-up values for the tests; the clock can be advanced instead of waiting. */
final class TestData {

  static final String ACCESS = "secret-access-token";
  static final String REFRESH = "secret-refresh-token";
  static final String ID_TOKEN = "secret-id-token";
  static final String SECRET = "secret-client-secret";
  static final String NAME = "Erika Erfunden";
  static final Duration INACTIVE = Duration.ofMinutes(30);
  static final Duration AT_MOST = Duration.ofHours(8);
  static final ExpiryRules RULES = new ExpiryRules(INACTIVE, AT_MOST);

  static final class SettableClock extends Clock {
    private volatile Instant now = Instant.parse("2026-12-30T08:00:00Z");

    void ahead(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public Instant instant() {
      return now;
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
    var registration = ClientRegistration.withRegistrationId("test")
        .clientId("customer")
        .clientSecret(SECRET)
        .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
        .redirectUri("https://app.example.com/bff/callback")
        .authorizationUri("https://login.example.com/auth")
        .tokenUri("https://login.example.com/token")
        .build();
    var now = Instant.parse("2026-12-30T08:00:00Z");
    return new OAuth2AuthorizedClient(registration, "erika",
        new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, ACCESS, now, now.plusSeconds(60),
            Set.of("openid")),
        new OAuth2RefreshToken(REFRESH, now));
  }

  static OAuth2AuthorizationRequest request(String state) {
    return OAuth2AuthorizationRequest.authorizationCode()
        .authorizationUri("https://login.example.com/auth")
        .clientId("customer")
        .state(state)
        .build();
  }

  private TestData() {}
}
