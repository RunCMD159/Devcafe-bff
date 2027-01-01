package de.devcafe.tokenhandler.store;

import static de.devcafe.tokenhandler.store.TestData.RULES;
import static org.assertj.core.api.Assertions.assertThat;

import de.devcafe.tokenhandler.Session;
import java.util.Optional;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** Deleting always wins: a concurrent refresh must not revive a logged-out session (ADR 0002). */
@Timeout(10)
class RaceTest {

  private final TestData.SettableClock clock = new TestData.SettableClock();
  private final InMemorySessionStore store = new InMemorySessionStore(RULES, clock);
  private final Sessions sessions = new Sessions(store, RULES, clock);

  private String renewed() {
    return sessions.create(TestData.client(), TestData.ID_TOKEN, TestData.NAME);
  }

  private static Session renamed(Session s) {
    return new Session(s.client(), s.idToken(), "changed", s.createdAt(), s.lastUsed());
  }

  @Test
  @DisplayName("REQ-030: A deletion during an update also removes its result")
  void deleteDuringUpdate() throws Exception {
    var id = renewed();
    var removed = new AtomicReference<Optional<Session>>();
    var deleter = new Thread(() -> removed.set(sessions.delete(id)));
    sessions.update(id, s -> {
      deleter.start();
      // Continue only once the deletion is waiting for the lock (or, if there were none, has already finished).
      while (deleter.getState() != Thread.State.BLOCKED && deleter.getState() != Thread.State.TERMINATED) {
        Thread.onSpinWait();
      }
      return renamed(s);
    });
    deleter.join();
    assertThat(removed.get()).map(Session::displayName).contains("changed");
    assertThat(store.read(id)).isEmpty();
  }

  @RepeatedTest(200)
  @DisplayName("REQ-030: Concurrent updating and deleting never leaves the session behind")
  void updateVersusDelete() throws Exception {
    race(id -> sessions.update(id, RaceTest::renamed));
  }

  @RepeatedTest(200)
  @DisplayName("REQ-030: Concurrent reading and deleting never leaves the session behind")
  void readVersusDelete() throws Exception {
    race(sessions::read);
  }

  private interface Access {
    void onto(String id);
  }

  private void race(Access access) throws Exception {
    var id = renewed();
    var start = new CyclicBarrier(2);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var a = pool.submit(() -> {
        start.await();
        access.onto(id);
        return null;
      });
      var b = pool.submit(() -> {
        start.await();
        sessions.delete(id);
        return null;
      });
      a.get(5, TimeUnit.SECONDS);
      b.get(5, TimeUnit.SECONDS);
    }
    assertThat(store.read(id)).isEmpty();
  }
}
