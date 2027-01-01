package de.devcafe.tokenhandler;

import java.io.Serial;
import java.io.Serializable;
import java.time.Instant;
import java.util.Objects;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;

/**
 * Content of a session. It lives only on the server; the browser knows nothing but the random id (REQ-028, REQ-029).
 *
 * @param client tokens of the user as delivered by Spring Security. It also contains the client registration including
 * the client secret: a store outside of main memory has to protect the values accordingly.
 * @param idToken hint to the identity server at logout
 * @param displayName name for the user interface
 * @param createdAt time of the login, start of the maximum duration (REQ-030)
 * @param lastUsed last request, start of the inactivity period (REQ-030)
 */
public record Session(OAuth2AuthorizedClient client, String idToken, String displayName, Instant createdAt,
    Instant lastUsed) implements Serializable {

  @Serial
  private static final long serialVersionUID = 1L;

  public Session {
    Objects.requireNonNull(client, "client");
    Objects.requireNonNull(idToken, "idToken");
    Objects.requireNonNull(displayName, "anzeigename");
    Objects.requireNonNull(createdAt, "erstellt");
    Objects.requireNonNull(lastUsed, "zuletztBenutzt");
  }

  // The default of a record would print tokens and name as soon as somebody logs the session (NFR-016).
  @Override
  public String toString() {
    return "Session[createdAt=" + createdAt + ", lastUsed=" + lastUsed + "]";
  }
}
