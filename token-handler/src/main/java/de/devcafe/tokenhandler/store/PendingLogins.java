package de.devcafe.tokenhandler.store;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

/**
 * Logins that have been started but not yet completed, bound to the cookie {@code __Host-login} (REQ-025, REQ-027).
 * state, nonce and PKCE verifier stay on the server. They are neither session nor token and are always held in memory.
 */
public class PendingLogins {

  private record PendingLogin(OAuth2AuthorizationRequest request, Instant until) {}

  private final Clock clock;
  private final Duration validity;
  private final Map<String, PendingLogin> pending;

  public PendingLogins(Clock clock, Duration validity, int maxCount) {
    this.clock = clock;
    this.validity = validity;
    // Bounded: every started login occupies memory, even without authentication (NFR-014). The oldest one is dropped
    // first.
    this.pending = new LinkedHashMap<>() {
      @Override
      protected boolean removeEldestEntry(Map.Entry<String, PendingLogin> oldest) {
        return size() > maxCount;
      }
    };
  }

  /** Remembers a started login and returns the id for the cookie. */
  public synchronized String create(OAuth2AuthorizationRequest request) {
    var id = Identifiers.newId();
    pending.put(id, new PendingLogin(request, clock.instant().plus(validity)));
    return id;
  }

  // Only id and state together: this way a planted response at the callback does not create a session.
  public synchronized Optional<OAuth2AuthorizationRequest> read(String id, String state) {
    var entry = pending.get(id);
    if (entry == null || !clock.instant().isBefore(entry.until()) || !entry.request().getState().equals(state)) {
      return Optional.empty();
    }
    return Optional.of(entry.request());
  }

  /** Like {@link #read}, but only possible once: checking and removing happen under the same lock. */
  public synchronized Optional<OAuth2AuthorizationRequest> take(String id, String state) {
    var request = read(id, state);
    request.ifPresent(a -> pending.remove(id));
    return request;
  }

  public synchronized void cleanUp() {
    var now = clock.instant();
    pending.values().removeIf(e -> !now.isBefore(e.until()));
  }

  synchronized int count() {
    return pending.size();
  }
}
