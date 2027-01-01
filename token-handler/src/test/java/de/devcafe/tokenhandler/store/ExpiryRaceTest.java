package de.devcafe.tokenhandler.store;

import static de.devcafe.tokenhandler.store.TestData.INACTIVE;
import static de.devcafe.tokenhandler.store.TestData.RULES;
import static org.assertj.core.api.Assertions.assertThat;

import de.devcafe.tokenhandler.Session;
import de.devcafe.tokenhandler.SessionStore;
import java.time.Duration;
import java.util.Optional;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Races between expiry and extension. A test store deliberately pushes parallel events between two accesses; the clock
 * is set. This way every order runs identically, without threads and without waiting.
 */
class ExpiryRaceTest {

  private final TestData.SettableClock clock = new TestData.SettableClock();
  private final InterleavedStore store = new InterleavedStore(new InMemorySessionStore(RULES, clock));
  private final Sessions sessions = new Sessions(store, RULES, clock);

  private String renewed() {
    return sessions.create(TestData.client(), TestData.ID_TOKEN, TestData.NAME);
  }

  @Test
  @DisplayName("REQ-030: A session just extended in parallel is not deleted because of an outdated snapshot")
  void extensionBetweenReadAndDecision() {
    var id = renewed();
    clock.ahead(INACTIVE.minusMinutes(1));
    store.afterRead = () -> {
      assertThat(sessions.read(id)).isPresent();
      clock.ahead(Duration.ofMinutes(1));
    };

    assertThat(sessions.read(id)).isPresent();
    assertThat(store.real.read(id)).isPresent();
  }

  @Test
  @DisplayName("REQ-030: If the deadline passes before the store updates, reading extends nothing any more")
  void expiryBeforeUpdateOnRead() {
    var id = renewed();
    clock.ahead(INACTIVE.minusSeconds(1));
    store.beforeUpdate = () -> clock.ahead(Duration.ofSeconds(1));

    assertThat(sessions.read(id)).isEmpty();
    assertThat(store.real.read(id)).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: If the deadline passes before the store updates, the change is no longer executed")
  void expiryBeforeUpdate() {
    var id = renewed();
    clock.ahead(INACTIVE.minusSeconds(1));
    store.beforeUpdate = () -> clock.ahead(Duration.ofSeconds(1));
    var calls = new int[1];

    assertThat(sessions.update(id, s -> {
      calls[0]++;
      return s;
    })).isEmpty();
    assertThat(calls[0]).isZero();
    assertThat(store.real.read(id)).isEmpty();
  }

  /** Passes everything through and runs a parallel event once at one point. */
  private static final class InterleavedStore implements SessionStore {
    private final SessionStore real;
    Runnable afterRead;
    Runnable beforeUpdate;

    InterleavedStore(SessionStore real) {
      this.real = real;
    }

    @Override
    public void create(String id, Session session) {
      real.create(id, session);
    }

    @Override
    public Optional<Session> read(String id) {
      var snapshot = real.read(id);
      var event = afterRead;
      afterRead = null;
      if (event != null) {
        event.run();
      }
      return snapshot;
    }

    @Override
    public Optional<Session> update(String id, UnaryOperator<Session> change) {
      var event = beforeUpdate;
      beforeUpdate = null;
      if (event != null) {
        event.run();
      }
      return real.update(id, change);
    }

    @Override
    public Optional<Session> delete(String id) {
      return real.delete(id);
    }
  }
}
