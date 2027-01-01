package de.devcafe.tokenhandler.store;

import static de.devcafe.tokenhandler.store.TestData.request;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PendingLoginsTest {

  private final TestData.SettableClock clock = new TestData.SettableClock();
  private final PendingLogins logins = new PendingLogins(clock, Duration.ofMinutes(10), 3);

  @Test
  @DisplayName("REQ-028: The id of a pending login is 256 bits of randomness and does not contain a state")
  void id() {
    var id = logins.create(request("state-1"));
    assertThat(Base64.getUrlDecoder().decode(id)).hasSize(32);
    assertThat(id).isNotEqualTo(logins.create(request("state-1"))).doesNotContain("state-1");
  }

  @Test
  @DisplayName("REQ-028: A pending login needs id and matching state and is valid only once")
  void once() {
    var id = logins.create(request("state-1"));
    assertThat(logins.take(id, "wrong")).isEmpty();
    assertThat(logins.take(id, null)).isEmpty();
    assertThat(logins.take("wrong", "state-1")).isEmpty();
    assertThat(logins.take(null, "state-1")).isEmpty();
    assertThat(logins.read(id, "state-1")).isPresent();
    assertThat(logins.take(id, "state-1")).isPresent();
    assertThat(logins.take(id, "state-1")).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: A pending login lapses after 10 minutes")
  void lapses() {
    var id = logins.create(request("s"));
    clock.ahead(Duration.ofMinutes(10).minusSeconds(1));
    assertThat(logins.read(id, "s")).isPresent();
    clock.ahead(Duration.ofSeconds(1));
    assertThat(logins.read(id, "s")).isEmpty();
    assertThat(logins.take(id, "s")).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: The number of pending logins is limited, the oldest one is dropped first")
  void bounded() {
    var firstOne = logins.create(request("1"));
    var secondOne = logins.create(request("2"));
    logins.create(request("3"));
    logins.create(request("4"));
    assertThat(logins.count()).isEqualTo(3);
    assertThat(logins.read(firstOne, "1")).isEmpty();
    assertThat(logins.read(secondOne, "2")).isPresent();
  }

  @Test
  @DisplayName("REQ-030: Cleanup removes expired pending logins without a request")
  void cleanUp() {
    logins.create(request("old"));
    clock.ahead(Duration.ofMinutes(5));
    logins.create(request("renewed"));
    clock.ahead(Duration.ofMinutes(5));
    logins.cleanUp();
    assertThat(logins.count()).isEqualTo(1);
  }

  @Test
  @DisplayName("REQ-030: Cleanup runs regularly, also after an error, and ends on close")
  void regularly() throws Exception {
    var runs = new CountDownLatch(3);
    var cleaner = new Cleaner(Duration.ofMillis(5), () -> {
      runs.countDown();
      throw new IllegalStateException("Error in the store");
    });
    try (cleaner) {
      assertThat(runs.await(5, TimeUnit.SECONDS)).isTrue();
      assertThat(cleaner.ended()).isFalse();
    }
    assertThat(cleaner.ended()).isTrue();
  }
}
