package de.devcafe.tokenhandler.config;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Properties under {@code token-handler}; {@link #validate} aborts startup on missing or insecure values (REQ-048).
 *
 * <p>The client secret belongs in a file, not in the environment or configuration (NFR-012): with {@code
 * spring.config.import=configtree:/run/secrets/} Spring reads every file there as a property. For this the Docker
 * secret has to be named {@code token-handler.client-secret}.
 *
 * @param issuer address of the identity server, HTTPS only
 * @param redirectUri public address of the callback, ends with {@code /bff/callback}
 * @param logoutRedirectUri return after the logout; if not set, the start page next to the callback
 * @param protectedPaths paths that require session and CSRF header; {@code /bff/user} and {@code /bff/logout} always
 */
@ConfigurationProperties("token-handler")
public record TokenHandlerProperties(String issuer, String clientId, String clientSecret, String redirectUri,
    String logoutRedirectUri, List<String> scopes, List<String> protectedPaths, SessionLimits session,
    PendingLoginLimits pendingLogins, Duration cleanupInterval) {

  private static final String CALLBACK = "/bff/callback";
  private static final Duration INACTIVITY = Duration.ofMinutes(30);
  private static final Duration MAX_DURATION = Duration.ofHours(8);
  private static final Duration LOGIN_VALIDITY = Duration.ofMinutes(10);
  private static final Duration MAX_CLEANUP_INTERVAL = Duration.ofMinutes(10);
  private static final int MAX_LOGINS = 100_000;

  /** Limits of the session; they can only be shortened (REQ-030). */
  public record SessionLimits(Duration inactivity, Duration maxDuration) {
    public SessionLimits {
      inactivity = inactivity == null ? INACTIVITY : inactivity;
      maxDuration = maxDuration == null ? MAX_DURATION : maxDuration;
    }
  }

  /** Limits for started logins (NFR-014). */
  public record PendingLoginLimits(Duration validity, Integer maxCount) {
    public PendingLoginLimits {
      validity = validity == null ? LOGIN_VALIDITY : validity;
      maxCount = maxCount == null ? 1000 : maxCount;
    }
  }

  public TokenHandlerProperties {
    scopes = scopes == null ? List.of("openid", "profile") : List.copyOf(scopes);
    protectedPaths = protectedPaths == null ? List.of("/api/**") : List.copyOf(protectedPaths);
    session = session == null ? new SessionLimits(null, null) : session;
    pendingLogins = pendingLogins == null ? new PendingLoginLimits(null, null) : pendingLogins;
    cleanupInterval = cleanupInterval == null ? Duration.ofMinutes(1) : cleanupInterval;
  }

  @Override
  public String logoutRedirectUri() {
    // The callback ends with /bff/callback; one level higher is the start page, also below a context path.
    return logoutRedirectUri != null ? logoutRedirectUri : URI.create(redirectUri).resolve("..").toString();
  }

  /**
   * Validates all values. The messages name only the property, never its value: even an address can contain a password.
   */
  void validate() {
    https("issuer", issuer);
    requireSet("client-id", clientId);
    requireSet("client-secret", clientSecret);
    // HTTPS only: the code arrives via the callback, and __Host cookies only exist there.
    require(https("redirect-uri", redirectUri).getPath().endsWith(CALLBACK), "redirect-uri",
        "must end with " + CALLBACK + "");
    if (logoutRedirectUri != null) {
      https("logout-redirect-uri", logoutRedirectUri);
    }
    require(scopes.contains("openid"), "scopes", "must contain openid");
    // An empty list would silently switch off the check of session and CSRF header for the API.
    require(!protectedPaths.isEmpty() && protectedPaths.stream().allMatch(p -> p.startsWith("/")),
        "protected-paths", "needs at least one path, each starting with /");
    atMost("session.inactivity", session.inactivity(), INACTIVITY);
    atMost("session.max-duration", session.maxDuration(), MAX_DURATION);
    atMost("pending-logins.validity", pendingLogins.validity(), LOGIN_VALIDITY);
    atMost("cleanup-interval", cleanupInterval, MAX_CLEANUP_INTERVAL);
    require(pendingLogins.maxCount() > 0 && pendingLogins.maxCount() <= MAX_LOGINS,
        "pending-logins.max-count", "must be between 1 and " + MAX_LOGINS + "");
  }

  private static void requireSet(String name, String value) {
    require(value != null && !value.isBlank(), name, "is missing");
  }

  private static URI https(String name, String value) {
    requireSet(name, value);
    URI address;
    try {
      address = new URI(value);
    } catch (URISyntaxException e) {
      // Without cause: its message would contain the value.
      throw error(name, "is not a valid address");
    }
    require("https".equalsIgnoreCase(address.getScheme()) && address.getHost() != null
        && address.getRawUserInfo() == null && address.getRawQuery() == null && address.getRawFragment() == null,
        name, "must be an https address without user, query and fragment");
    return address;
  }

  private static void atMost(String name, Duration value, Duration limit) {
    require(value.isPositive() && value.compareTo(limit) <= 0, name,
        "must be greater than 0 and at most " + limit.toMinutes() + " minutes");
  }

  private static void require(boolean satisfied, String name, String reason) {
    if (!satisfied) {
      throw error(name, reason);
    }
  }

  private static IllegalStateException error(String name, String reason) {
    return new IllegalStateException("token-handler." + name + " " + reason + ".");
  }

  // The default of a record would print the client secret.
  @Override
  public String toString() {
    return "TokenHandlerProperties[clientSecret=***]";
  }
}
