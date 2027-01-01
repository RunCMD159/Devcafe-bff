package de.devcafe.tokenhandler.store;

import static de.devcafe.tokenhandler.store.TestData.ID_TOKEN;
import static de.devcafe.tokenhandler.store.TestData.NAME;
import static de.devcafe.tokenhandler.store.TestData.RULES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.devcafe.tokenhandler.Session;
import java.time.Duration;
import java.util.Base64;
import java.util.HashSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SessionsTest {

  private final TestData.SettableClock clock = new TestData.SettableClock();
  private final InMemorySessionStore store = new InMemorySessionStore(RULES, clock);
  private final Sessions sessions = new Sessions(store, RULES, clock);

  private String renewed() {
    return sessions.create(TestData.client(), ID_TOKEN, NAME);
  }

  @Test
  @DisplayName("REQ-028: Ids are 256 bits of randomness, different per login and do not contain a token")
  void ids() {
    var all = new HashSet<String>();
    for (int i = 0; i < 1000; i++) {
      var id = renewed();
      assertThat(Base64.getUrlDecoder().decode(id)).hasSize(32);
      assertThat(id).doesNotContain(TestData.ACCESS, TestData.REFRESH, ID_TOKEN);
      all.add(id);
    }
    assertThat(all).hasSize(1000);
  }

  @Test
  @DisplayName("REQ-028: An unknown or missing id yields no session")
  void unknown() {
    renewed();
    assertThat(sessions.read("made-up")).isEmpty();
    assertThat(sessions.read(null)).isEmpty();
    assertThat(sessions.update("made-up", s -> s)).isEmpty();
    assertThat(sessions.update(null, s -> s)).isEmpty();
    assertThat(sessions.delete("made-up")).isEmpty();
    assertThat(sessions.delete(null)).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: After 30 minutes without a request the session is ended and removed")
  void inactive() {
    var id = renewed();
    clock.ahead(Duration.ofMinutes(30));
    assertThat(sessions.read(id)).isEmpty();
    assertThat(store.read(id)).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: Reading counts as activity and moves the inactivity deadline")
  void readIsActivity() {
    var id = renewed();
    for (int i = 0; i < 3; i++) {
      clock.ahead(Duration.ofMinutes(29));
      assertThat(sessions.read(id)).isPresent();
    }
    assertThat(sessions.read(id).orElseThrow().lastUsed()).isEqualTo(clock.instant());
  }

  @Test
  @DisplayName("REQ-030: Eight hours after the login the session is ended despite activity")
  void maxDuration() {
    var id = renewed();
    for (int i = 0; i < 23; i++) {
      clock.ahead(Duration.ofMinutes(20));
      assertThat(sessions.read(id)).isPresent();
    }
    clock.ahead(Duration.ofMinutes(20));
    assertThat(sessions.read(id)).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: An expired session can no longer be updated")
  void expiredNotUpdatable() {
    var id = renewed();
    clock.ahead(Duration.ofMinutes(30));
    var calls = new int[1];
    assertThat(sessions.update(id, s -> {
      calls[0]++;
      return s;
    })).isEmpty();
    assertThat(calls[0]).isZero();
    assertThat(store.read(id)).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: A change extends neither the maximum duration nor the inactivity period")
  void updateDoesNotExtend() {
    var id = renewed();
    var before = store.read(id).orElseThrow();
    clock.ahead(Duration.ofMinutes(10));
    var afterwards = sessions.update(id,
        s -> new Session(s.client(), s.idToken(), "New", clock.instant(), clock.instant())).orElseThrow();
    assertThat(afterwards.displayName()).isEqualTo("New");
    assertThat(afterwards.createdAt()).isEqualTo(before.createdAt());
    assertThat(afterwards.lastUsed()).isEqualTo(before.lastUsed());
    assertThat(store.read(id)).contains(afterwards);
  }

  @Test
  @DisplayName("REQ-030: Deleting returns the removed snapshot, afterwards the session is unknown")
  void delete() {
    var id = renewed();
    assertThat(sessions.delete(id)).map(Session::displayName).contains(NAME);
    assertThat(sessions.read(id)).isEmpty();
    assertThat(sessions.update(id, s -> s)).isEmpty();
    assertThat(sessions.read(id)).isEmpty();
  }

  @Test
  @DisplayName("REQ-030: Cleanup removes only expired sessions")
  void cleanUp() {
    var old = renewed();
    clock.ahead(Duration.ofMinutes(20));
    var fresh = renewed();
    clock.ahead(Duration.ofMinutes(10));
    store.cleanUp();
    assertThat(store.read(old)).isEmpty();
    assertThat(store.read(fresh)).isPresent();
  }

  @Test
  @DisplayName("REQ-047: If a change yields nothing, the session is kept")
  void updateWithoutResult() {
    var id = renewed();
    assertThatThrownBy(() -> store.update(id, s -> null)).isInstanceOf(NullPointerException.class);
    assertThat(store.read(id)).isPresent();
  }

  @Test
  @DisplayName("REQ-028: The string representation of a session reveals neither token nor name nor secret")
  void stringRepresentation() {
    var text = store.read(renewed()).orElseThrow().toString();
    assertThat(text).doesNotContain(TestData.ACCESS, TestData.REFRESH, ID_TOKEN, NAME, TestData.SECRET);
  }
}
