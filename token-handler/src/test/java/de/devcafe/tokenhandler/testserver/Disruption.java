package de.devcafe.tokenhandler.testserver;

import java.net.URI;
import java.util.concurrent.CountDownLatch;

/**
 * Permanent disruption of an endpoint, valid until {@link TestIdentityServer#clearDisruption} or {@link
 * TestIdentityServer#reset}. Hanging and delaying are done by {@link TestIdentityServer#pause}.
 */
public final class Disruption {

  enum Kind {
    REJECTION,
    SERVER_ERROR,
    ABORT,
    RESPONSE,
    FORWARDING,
    ABORT_AFTER_HEADERS,
    TRICKLE
  }

  final Kind kind;
  final String errorCode;
  final int status;

  /** Body for {@code RESPONSE}, target for {@code FORWARDING}. */
  String content;

  /** Ends the trickling. */
  final CountDownLatch end = new CountDownLatch(1);

  private Disruption(Kind kind, String errorCode, int status) {
    this.kind = kind;
    this.errorCode = errorCode;
    this.status = status;
  }

  /**
   * OAuth error response: at the authorization endpoint a redirect back with {@code error}, otherwise 400 (for {@code
   * invalid_client} 401) with JSON.
   */
  public static Disruption rejection(String errorCode) {
    return new Disruption(Kind.REJECTION, errorCode, "invalid_client".equals(errorCode) ? 401 : 400);
  }

  /** Response with 5xx without body. */
  public static Disruption serverError(int status) {
    if (status < 500 || status > 599) {
      throw new IllegalArgumentException("Server errors must be between 500 and 599");
    }
    return new Disruption(Kind.SERVER_ERROR, null, status);
  }

  /** Close the connection without any response. */
  public static Disruption connectionAbort() {
    return new Disruption(Kind.ABORT, null, 0);
  }

  /** Arbitrary response with JSON body, for example an unusable one with 200. */
  public static Disruption response(int status, String content) {
    var disruption = new Disruption(Kind.RESPONSE, null, status);
    disruption.content = content;
    return disruption;
  }

  /** Redirect with 302 to the target. */
  public static Disruption forwarding(URI target) {
    var disruption = new Disruption(Kind.FORWARDING, null, 302);
    disruption.content = target.toString();
    return disruption;
  }

  /** Status and headers arrive, then the connection ends in the middle of the body. */
  public static Disruption abortAfterHeaders() {
    return new Disruption(Kind.ABORT_AFTER_HEADERS, null, 200);
  }

  /** Status and headers arrive, then the body trickles without end: one character every 100 ms. */
  public static Disruption trickle() {
    return new Disruption(Kind.TRICKLE, null, 200);
  }
}
