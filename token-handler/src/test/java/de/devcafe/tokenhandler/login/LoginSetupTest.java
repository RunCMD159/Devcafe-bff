package de.devcafe.tokenhandler.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.devcafe.tokenhandler.testserver.TestIdentityServer;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;

class LoginSetupTest {

  private static final String ISSUER = "https://login.example.com/realms/devcafe";

  private static Map<String, Object> metadata() {
    return new HashMap<>(Map.of("issuer", ISSUER, "authorization_endpoint", ISSUER + "/auth", "token_endpoint",
        ISSUER + "/token", "jwks_uri", ISSUER + "/certs", "revocation_endpoint", ISSUER + "/revoke"));
  }

  @Test
  @DisplayName("REQ-025: Consistent metadata of the identity server is accepted")
  void consistent() {
    Registration.validate(metadata(), ISSUER);
  }

  @ParameterizedTest
  @CsvSource({
      "issuer,https://login.example.com/realms/other", "issuer,https://login.example.com/realms/devcafe/",
      "authorization_endpoint,http://login.example.com/auth", "token_endpoint,http://login.example.com/token",
      "jwks_uri,http://login.example.com/certs", "revocation_endpoint,http://login.example.com/revoke",
      "end_session_endpoint,/logout", "token_endpoint,", "jwks_uri,", "authorization_endpoint,"})
  @DisplayName("REQ-025: A foreign issuer, a missing one or an endpoint without HTTPS is rejected")
  void inconsistent(String name, String value) {
    var metadata = metadata();
    if (value == null) {
      metadata.remove(name);
    } else {
      metadata.put(name, value);
    }

    assertThatThrownBy(() -> Registration.validate(metadata, ISSUER))
        .isInstanceOf(IdentityServerUnreachable.class);
  }

  @Test
  @DisplayName("REQ-025: If the loaded identity server reports a different issuer, no login starts")
  void otherIssuer() {
    try (var idp = TestIdentityServer.start()) {
      var connection = new IdentityServerConnection(idp.trust().sslContext());
      // The same server under a different name: it still calls itself 127.0.0.1.
      var registration = new Registration(idp.issuer().replace("127.0.0.1", "localhost"), idp.clientId(),
          "test-only", "https://app.example.com/bff/callback", List.of("openid"), connection);

      assertThatThrownBy(() -> registration.findByRegistrationId(Registration.ID))
          .isInstanceOf(IdentityServerUnreachable.class).hasMessageContaining("invalid");
    }
  }

  @ParameterizedTest
  @CsvSource(value = {"Erika Erfunden,erika,Erika Erfunden", "NULL,erika,erika", "' ',erika,erika", "NULL,NULL,sub-7"},
      nullValues = "NULL")
  @DisplayName("REQ-031: The display name is name, otherwise preferred_username, otherwise subject")
  void displayName(String name, String user, String expected) {
    var values = new HashMap<String, Object>(Map.of("sub", "sub-7"));
    if (name != null) {
      values.put("name", name);
    }
    if (user != null) {
      values.put("preferred_username", user);
    }
    var token = new OidcIdToken("x", Instant.EPOCH, Instant.EPOCH.plusSeconds(1), values);

    assertThat(LoginSuccess.displayName(new DefaultOidcUser(List.of(), token))).isEqualTo(expected);
  }
}
