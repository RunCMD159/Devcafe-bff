package de.devcafe.tokenhandler.login;

import static org.assertj.core.api.Assertions.assertThat;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LoginSuccessTest {

  private static String idToken(String sid) {
    return new PlainJWT(new JWTClaimsSet.Builder().claim("sid", sid).build()).serialize();
  }

  @Test
  @DisplayName("REQ-042: Only a replaced login of the same identity server session keeps its refresh token unrevoked")
  void sameProviderSession() {
    assertThat(LoginSuccess.sameProviderSession(idToken("a"), "a")).isTrue();
    assertThat(LoginSuccess.sameProviderSession(idToken("a"), "b")).isFalse();
    assertThat(LoginSuccess.sameProviderSession(idToken(null), null)).isFalse();
    assertThat(LoginSuccess.sameProviderSession(idToken(null), "a")).isFalse();
    assertThat(LoginSuccess.sameProviderSession("not a token", "a")).isFalse();
  }
}
