package de.devcafe.tokenhandler;

import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Store for sessions and tokens (ADR 0002). An application replaces the supplied in-memory store by providing a bean of
 * this type (REQ-047).
 *
 * <p>The library generates the ids and decides about expiry (REQ-030); a store does not need to be able to do either.
 * It should, however, remove old entries itself, for example through a lifetime of at most the maximum duration. Ids
 * and contents do not belong in any log.
 *
 * <p>All methods have to tolerate concurrent calls. {@link #update} and {@link #delete} are atomic per id: after
 * deletion no concurrent update may recreate the session. Otherwise a logged-out session would come back through a
 * parallel refresh.
 */
public interface SessionStore {

  /** Creates a session under a new id. */
  void create(String id, Session session);

  Optional<Session> read(String id);

  /**
   * Updates a session, but only if it still exists.
   *
   * @param change computes the new snapshot. It never returns {@code null}, calls neither the store nor the network and
   * may be executed several times (optimistic locking).
   * @return the stored snapshot, or empty if the session does not exist (any more)
   */
  Optional<Session> update(String id, UnaryOperator<Session> change);

  /**
   * Removes a session.
   *
   * @return the removed snapshot. The logout revokes exactly these tokens; separate reading and deleting could lose a
   * refresh token renewed in between (REQ-042).
   */
  Optional<Session> delete(String id);
}
