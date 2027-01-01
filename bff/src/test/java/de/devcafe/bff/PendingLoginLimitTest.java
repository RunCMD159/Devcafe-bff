package de.devcafe.bff;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "token-handler.pending-logins.max-count=2")
class PendingLoginLimitTest extends BffHttpTest {

  @Test
  @DisplayName("NFR-014: The number of pending logins is limited, the oldest one is dropped")
  void bounded() throws Exception {
    var first = begin();
    var second = begin();
    var third = begin();

    assertThat(fetch(first.callback(), "Cookie", first.cookie()).statusCode()).isEqualTo(400);
    assertThat(fetch(second.callback(), "Cookie", second.cookie()).statusCode()).isEqualTo(303);
    assertThat(fetch(third.callback(), "Cookie", third.cookie()).statusCode()).isEqualTo(303);
  }
}
