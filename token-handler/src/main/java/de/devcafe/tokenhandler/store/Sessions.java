package de.devcafe.tokenhandler.store;

import de.devcafe.tokenhandler.Session;
import de.devcafe.tokenhandler.SessionStore;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import java.util.function.UnaryOperator;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;

/**
 * The only access of the library to the sessions. It enforces expiry on top of every store, including a custom one of
 * the application (REQ-030, REQ-047): an expired session behaves like none and is deleted in the process.
 */
public class Sessions {

  private final SessionStore store;
  private final ExpiryRules rules;
  private final Clock clock;

  public Sessions(SessionStore store, ExpiryRules rules, Clock clock) {
    this.store = store;
    this.rules = rules;
    this.clock = clock;
  }

  /** The time of the library by which it judges every expiry. */
  public Instant now() {
    return clock.instant();
  }

  /**
   * Creates a session after a login. The id is always new; one brought along by the browser is never adopted (REQ-026,
   * REQ-028).
   */
  public String create(OAuth2AuthorizedClient client, String idToken, String displayName) {
    var id = Identifiers.newId();
    var now = clock.instant();
    try {
      store.create(id, new Session(client, idToken, displayName, now, now));
    } catch (RuntimeException e) {
      // A custom store may have saved before it failed: do not leave a session without an owner behind.
      remove(id);
      throw e;
    }
    return id;
  }

  /** Reads the session of a request. Every read counts as activity (REQ-030). */
  public Optional<Session> read(String id) {
    return read(id, true);
  }

  /**
   * Like {@link #read(String)}. A request that is rejected does not extend the inactivity period.
   *
   * @param asActivity whether the request counts as usage
   */
  public Optional<Session> read(String id, boolean asActivity) {
    // Unknown ids do not trigger a write access. Only checked() decides about expiry.
    if (id == null || store.read(id).isEmpty()) {
      return Optional.empty();
    }
    return checked(id, (old, now) -> asActivity ? used(old, now) : old);
  }

  /**
   * Updates a session only if it still exists and has not expired. The timestamps stay, so that no change moves a
   * limit. The rules of {@link SessionStore#update} apply to the function.
   */
  public Optional<Session> update(String id, UnaryOperator<Session> change) {
    if (id == null) {
      return Optional.empty();
    }
    return checked(id, (old, now) -> {
      var renewed = change.apply(old);
      return new Session(renewed.client(), renewed.idToken(), renewed.displayName(), old.createdAt(), old.lastUsed());
    });
  }

  private Optional<Session> checked(String id, BiFunction<Session, Instant, Session> step) {
    var expired = new AtomicBoolean();
    // Read the clock and decide inside update, that is on the current snapshot and atomically: a snapshot or time read
    // earlier could delete a session extended in parallel or extend an expired one.
    var result = store.update(id, old -> {
      var now = clock.instant();
      // Set anew on every execution: the store may repeat the function.
      expired.set(rules.expired(old, now));
      return expired.get() ? old : step.apply(old, now);
    });
    if (expired.get()) {
      // Deleting separately is safe here: time does not run backwards, so nobody extends this session any more.
      store.delete(id);
      return Optional.empty();
    }
    return result;
  }

  /** Ends a session and returns its last snapshot, even if it had expired (for revocation). */
  public Optional<Session> delete(String id) {
    return id == null ? Optional.empty() : store.delete(id);
  }

  /** Deletes as far as possible: for cleaning up after an error that is reported itself. */
  public void remove(String id) {
    try {
      delete(id);
    } catch (RuntimeException e) {
      // No entry and no message: the caller logs the first error, and this text could name values.
    }
  }

  private static Session used(Session s, Instant now) {
    return now.isAfter(s.lastUsed())
        ? new Session(s.client(), s.idToken(), s.displayName(), s.createdAt(), now)
        : s;
  }
}
