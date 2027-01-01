package de.devcafe.tokenhandler.login;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.devcafe.tokenhandler.SessionEnded;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TokenRefreshTest {

  @Test
  @DisplayName("REQ-038: Without a session of the request there is no access token")
  void withoutActiveSession() {
    var tokens = new TokenRefresh(null, new IdentityServerConnection(null));

    assertThatThrownBy(tokens::validOne).isInstanceOf(SessionEnded.class);
  }
}
