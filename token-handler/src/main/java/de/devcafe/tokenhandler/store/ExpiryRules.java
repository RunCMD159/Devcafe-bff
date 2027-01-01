package de.devcafe.tokenhandler.store;

import de.devcafe.tokenhandler.Session;
import java.time.Duration;
import java.time.Instant;

/** The two limits of a session (REQ-030). The decision is always made on the server, never through the cookie. */
public record ExpiryRules(Duration inactivity, Duration maxDuration) {

  /** When a limit is reached, the session has expired. */
  public boolean expired(Session session, Instant now) {
    return !now.isBefore(session.lastUsed().plus(inactivity))
        || !now.isBefore(session.createdAt().plus(maxDuration));
  }
}
