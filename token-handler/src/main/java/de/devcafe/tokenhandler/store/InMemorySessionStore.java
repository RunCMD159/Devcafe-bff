package de.devcafe.tokenhandler.store;

import de.devcafe.tokenhandler.Session;
import de.devcafe.tokenhandler.SessionStore;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;

/**
 * Supplied in-memory store: after a restart all sessions are gone, and several instances do not share them.
 */
public class InMemorySessionStore implements SessionStore {

  private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();
  private final ExpiryRules rules;
  private final Clock clock;

  public InMemorySessionStore(ExpiryRules rules, Clock clock) {
    this.rules = rules;
    this.clock = clock;
  }

  @Override
  public void create(String id, Session session) {
    sessions.put(id, session);
  }

  @Override
  public Optional<Session> read(String id) {
    return Optional.ofNullable(sessions.get(id));
  }

  @Override
  public Optional<Session> update(String id, UnaryOperator<Session> change) {
    // computeIfPresent locks the entry: a concurrent delete waits and wins, and a deleted session is not recreated.
    // null would remove the entry and is therefore an error.
    return Optional.ofNullable(
        sessions.computeIfPresent(id, (k, old) -> Objects.requireNonNull(change.apply(old))));
  }

  @Override
  public Optional<Session> delete(String id) {
    return Optional.ofNullable(sessions.remove(id));
  }

  /** Removes expired sessions so that tokens do not stay in memory longer than necessary. */
  public void cleanUp() {
    var now = clock.instant();
    sessions.values().removeIf(s -> rules.expired(s, now));
  }
}
