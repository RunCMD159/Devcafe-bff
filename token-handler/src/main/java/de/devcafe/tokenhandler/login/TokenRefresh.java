package de.devcafe.tokenhandler.login;

import de.devcafe.tokenhandler.AccessTokenUnavailable;
import de.devcafe.tokenhandler.AccessTokens;
import de.devcafe.tokenhandler.Session;
import de.devcafe.tokenhandler.SessionEnded;
import de.devcafe.tokenhandler.store.Sessions;
import de.devcafe.tokenhandler.web.SessionAuthentication;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2RefreshTokenGrantRequest;
import org.springframework.security.oauth2.client.endpoint.RestClientRefreshTokenTokenResponseClient;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthorizationException;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;

/**
 * Renews expired access tokens (REQ-038). At most one refresh runs per session: with rotation a second one would
 * present a used refresh token, and the identity server would end the whole login (REQ-039).
 *
 * <p>This only holds within one instance (NFR-020).
 */
public class TokenRefresh implements AccessTokens {

  private static final Logger LOG = LoggerFactory.getLogger(TokenRefresh.class);

  private static final Duration LEAD_TIME = Duration.ofSeconds(10);
  // The running call ends after the timeout of the connection. The margin only takes effect if, for example, the store
  // hangs.
  private static final Duration WAIT_TIME = IdentityServerConnection.TIMEOUT.plusMillis(500);

  private final Sessions sessions;
  private final OAuth2AccessTokenResponseClient<OAuth2RefreshTokenGrantRequest> retrieval;
  private final Revocation revocation;
  // Only running refreshes: every entry disappears when its refresh ends, so the memory does not grow.
  private final ConcurrentHashMap<String, CompletableFuture<OAuth2AccessToken>> running = new ConcurrentHashMap<>();
  private final AtomicInteger waiters = new AtomicInteger();

  public TokenRefresh(Sessions sessions, IdentityServerConnection connection) {
    this.sessions = sessions;
    var client = new RestClientRefreshTokenTokenResponseClient();
    client.setRestClient(connection.tokenRetrieval());
    this.retrieval = client;
    this.revocation = new Revocation(connection);
  }

  @Override
  public OAuth2AccessToken validOne() {
    if (!(SecurityContextHolder.getContext().getAuthentication() instanceof SessionAuthentication authentication)) {
      throw new SessionEnded(false);
    }
    var token = authentication.session().client().getAccessToken();
    return applies(token) ? token : oncePerSession(authentication.id());
  }

  /** Requests that are currently waiting for the refresh of another one; for tests. */
  public int waiters() {
    return waiters.get();
  }

  private OAuth2AccessToken oncePerSession(String id) {
    var custom = new CompletableFuture<OAuth2AccessToken>();
    var other = running.putIfAbsent(id, custom);
    if (other != null) {
      return await(other);
    }
    // Deregister first, then report the result: whoever comes afterwards reads the session again.
    var orphaned = new AtomicReference<OAuth2AuthorizedClient>();
    try {
      var token = refresh(id, orphaned);
      running.remove(id, custom);
      custom.complete(token);
      return token;
    } catch (RuntimeException e) {
      running.remove(id, custom);
      custom.completeExceptionally(e);
      throw e;
    } finally {
      // Only still open after an Error; otherwise without effect.
      running.remove(id, custom);
      custom.completeExceptionally(new AccessTokenUnavailable());
      // Only now, after the waiting requests have their result: a slow identity server must not delay them.
      if (orphaned.get() != null) {
        revocation.revoke(orphaned.get().getClientRegistration(), orphaned.get().getRefreshToken());
      }
    }
  }

  // Waiting requests share the failure as well. Trying themselves one after another would take the timeout again for
  // each request.
  private OAuth2AccessToken await(CompletableFuture<OAuth2AccessToken> other) {
    waiters.incrementAndGet();
    try {
      return other.get(WAIT_TIME.toMillis(), TimeUnit.MILLISECONDS);
    } catch (ExecutionException e) {
      // A separate exception for each request.
      if (e.getCause() instanceof SessionEnded ended) {
        throw new SessionEnded(ended.deleteCookie());
      }
      throw new AccessTokenUnavailable();
    } catch (TimeoutException e) {
      throw new AccessTokenUnavailable();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new AccessTokenUnavailable();
    } finally {
      waiters.decrementAndGet();
    }
  }

  private OAuth2AccessToken refresh(String id, AtomicReference<OAuth2AuthorizedClient> orphaned) {
    try {
      return refreshStored(id, orphaned);
    } catch (SessionEnded | AccessTokenUnavailable e) {
      // Already logged where it was decided.
      throw e;
    } catch (RuntimeException e) {
      // Everything else is a disruption, including 4xx such as invalid_client (wrong setup) and an unusable response:
      // this says nothing about the refresh token, the session remains. Only type and class go into the log, messages
      // and causes can name responses or ids (NFR-016).
      LOG.warn("Refreshing the access token failed: {} ({})", LoginFailure.kind(e),
          NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName());
      throw new AccessTokenUnavailable();
    }
  }

  /** @param orphaned receives tokens that no session holds and that have to be revoked (REQ-042) */
  private OAuth2AccessToken refreshStored(String id, AtomicReference<OAuth2AuthorizedClient> orphaned) {
    // Read again: the snapshot from the start of the request may be outdated. This does not count as activity of its
    // own.
    var client = sessions.read(id, false).orElseThrow(() -> new SessionEnded(false)).client();
    if (applies(client.getAccessToken())) {
      return client.getAccessToken();
    }
    if (client.getRefreshToken() == null) {
      throw end(id, "no refresh token");
    }
    var start = sessions.now();
    OAuth2AccessTokenResponse response;
    try {
      response = retrieval.getTokenResponse(new OAuth2RefreshTokenGrantRequest(client.getClientRegistration(),
          client.getAccessToken(), client.getRefreshToken()));
    } catch (OAuth2AuthorizationException e) {
      // Only this says that the refresh token is no longer valid (REQ-040). A 5xx never arrives like this.
      if ("invalid_grant".equals(e.getError().getErrorCode())) {
        return rejected(id, client.getRefreshToken());
      }
      throw e;
    }
    // The ID token of the response stays unused and therefore unverified: the first one is enough as a hint at logout.
    var renewed = new OAuth2AuthorizedClient(client.getClientRegistration(), client.getPrincipalName(),
        LoginSuccess.onClock(response.getAccessToken(), start),
        response.getRefreshToken() != null ? response.getRefreshToken() : client.getRefreshToken());
    var stored = save(id, renewed, client.getRefreshToken(), orphaned);
    // Only now: if saving fails, the warning is the only entry for this refresh (REQ-053).
    LOG.info("Access token refreshed.");
    if (stored.isEmpty()) {
      // Logged out, replaced or expired in the meantime: the session is not recreated. Revoked only after a logout or a
      // login of another identity server session, otherwise this would end the new login (see Sessions.abandonTokens).
      if (sessions.tokensAbandoned(id)) {
        orphaned.set(renewed);
      }
      throw new SessionEnded(false);
    }
    return renewed.getAccessToken();
  }

  // The old refresh token is now used up, the new one exists only here. A second attempt is harmless: it replaces the
  // same thing and only in an existing session. If it fails too, the new token is lost, and with rotation the next
  // refresh ends the session. A buffer next to the store would be out of reach of the logout.
  private Optional<Session> save(String id, OAuth2AuthorizedClient renewed, OAuth2RefreshToken previous,
      AtomicReference<OAuth2AuthorizedClient> orphaned) {
    UnaryOperator<Session> replace =
        old -> new Session(renewed, old.idToken(), old.displayName(), old.createdAt(), old.lastUsed());
    try {
      return sessions.update(id, replace);
    } catch (RuntimeException firstOne) {
      try {
        return sessions.update(id, replace);
      } catch (RuntimeException secondOne) {
        // Without rotation the session still holds this very token: revoking it would end a living session.
        if (!renewed.getRefreshToken().getTokenValue().equals(previous.getTokenValue())) {
          orphaned.set(renewed);
        }
        throw secondOne;
      }
    }
  }

  /**
   * The identity server rejected {@code used}. With a store shared by several instances another one may have renewed the
   * session with it in the meantime; then the rejection says nothing about the session, and it stays (NFR-020).
   *
   * <p>Limit: {@link de.devcafe.tokenhandler.SessionStore} has no conditional delete. If the other instance has not yet
   * saved when the session is read here, or saves between reading and deleting, its session is deleted all the same.
   */
  private OAuth2AccessToken rejected(String id, OAuth2RefreshToken used) {
    // Reading decides inside the atomic update of the store, on its current snapshot.
    var other = sessions.read(id, false).map(Session::client)
        .filter(c -> c.getRefreshToken() != null && !c.getRefreshToken().getTokenValue().equals(used.getTokenValue()));
    if (other.isEmpty()) {
      throw end(id, "invalid_grant");
    }
    LOG.info("Refresh rejected, but another instance has renewed the session in the meantime; it stays.");
    var token = other.get().getAccessToken();
    if (!applies(token)) {
      // The next request refreshes with the new refresh token.
      throw new AccessTokenUnavailable();
    }
    return token;
  }

  private SessionEnded end(String id, String reason) {
    // Only whoever removed the session itself may delete the cookie: if it was already gone, for example through a new
    // login, the cookie in the browser now belongs to that session.
    var removed = sessions.delete(id).isPresent();
    LOG.warn("Refreshing the access token failed: {}, {}.", reason,
        removed ? "session ended" : "session no longer existed");
    return new SessionEnded(removed);
  }

  private boolean applies(OAuth2AccessToken token) {
    Instant expiry = token.getExpiresAt();
    if (expiry == null) {
      return false;
    }
    // At most half the lifetime: otherwise a short-lived token would be due as soon as it is issued.
    var leadTime = LEAD_TIME;
    if (token.getIssuedAt() != null) {
      var half = Duration.between(token.getIssuedAt(), expiry).dividedBy(2);
      leadTime = half.compareTo(LEAD_TIME) < 0 ? half : LEAD_TIME;
    }
    return sessions.now().plus(leadTime).isBefore(expiry);
  }
}
