package de.devcafe.tokenhandlerexample;

import static org.assertj.core.api.Assertions.assertThat;

import de.devcafe.tokenhandler.Session;
import de.devcafe.tokenhandler.SessionStore;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/** A session store of the application replaces the supplied one (REQ-047). */
@Import(CustomSessionStoreTest.OwnStore.class)
class CustomSessionStoreTest extends ExampleApplicationTest {

  /** Store of the application that records every access. */
  static final class RecordingStore implements SessionStore {
    final ConcurrentHashMap<String, Session> entries = new ConcurrentHashMap<>();
    final List<String> accesses = new CopyOnWriteArrayList<>();

    @Override
    public void create(String id, Session session) {
      accesses.add("create");
      entries.put(id, session);
    }

    @Override
    public Optional<Session> read(String id) {
      accesses.add("read");
      return Optional.ofNullable(entries.get(id));
    }

    @Override
    public Optional<Session> update(String id, UnaryOperator<Session> change) {
      accesses.add("update");
      return Optional.ofNullable(
          entries.computeIfPresent(id, (k, old) -> Objects.requireNonNull(change.apply(old))));
    }

    @Override
    public Optional<Session> delete(String id) {
      accesses.add("delete");
      return Optional.ofNullable(entries.remove(id));
    }
  }

  @TestConfiguration(proxyBeanMethods = false)
  static class OwnStore {
    @Bean
    RecordingStore recordingStore() {
      return new RecordingStore();
    }
  }

  @Autowired
  RecordingStore own;

  @Autowired
  ApplicationContext context;

  @Test
  @DisplayName("REQ-047: With a store of the application the library creates none of its own")
  void onlyStoreOfTheApplication() {
    assertThat(context.getBeansOfType(SessionStore.class).values()).containsExactly(own);
  }

  @Test
  @DisplayName("REQ-047: Login, refresh and logout go through the store of the application")
  void usesStoreOfTheApplication() throws Exception {
    var session = logIn();
    assertThat(own.accesses).containsExactly("create");
    assertThat(own.entries.containsKey(session)).isTrue();
    var issuedAtLogin = own.entries.get(session).client().getRefreshToken().getTokenValue();

    own.accesses.clear();
    clock.ahead(Duration.ofSeconds(60));
    assertThat(orders(session).statusCode()).isEqualTo(200);
    assertThat(IDP.refreshCalls()).isEqualTo(1);
    assertThat(own.accesses).contains("read", "update");
    assertThat(own.entries.get(session).client().getRefreshToken().getTokenValue().equals(issuedAtLogin)).isFalse();

    own.accesses.clear();
    assertThat(logout(session).statusCode()).isEqualTo(200);
    assertThat(own.accesses).contains("delete");
    assertThat(own.entries.isEmpty()).isTrue();
  }
}
