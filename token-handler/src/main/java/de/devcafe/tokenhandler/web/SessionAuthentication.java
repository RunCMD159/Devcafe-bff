package de.devcafe.tokenhandler.web;

import de.devcafe.tokenhandler.Session;
import java.io.Serial;
import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;

/**
 * Authentication of a request with a valid session. Later code of the same request gets id and snapshot from the {@code
 * SecurityContext} without reading the store again. After the request Spring Security clears the context.
 */
public final class SessionAuthentication extends AbstractAuthenticationToken {

  @Serial
  private static final long serialVersionUID = 1L;

  private final String id;
  private final Session session;

  SessionAuthentication(String id, Session session) {
    super(List.of());
    this.id = id;
    this.session = session;
    setAuthenticated(true);
  }

  public String id() {
    return id;
  }

  /** Snapshot at the start of the request. */
  public Session session() {
    return session;
  }

  /** Name of the user at the identity server, under which Spring Security keeps its tokens. */
  @Override
  public Object getPrincipal() {
    return session.client().getPrincipalName();
  }

  @Override
  public Object getCredentials() {
    return "";
  }

  // The default would print the user as soon as Spring Security logs the authentication (NFR-016).
  @Override
  public String toString() {
    return "SessionAuthentication";
  }
}
