package de.devcafe.tokenhandler.login;

/**
 * The identity server does not answer, or answers with unusable metadata. The message is a fixed text, at most with the
 * class name of the cause, and may go into a log; no cause is attached, because its message can contain parts of the response (NFR-016).
 */
public class IdentityServerUnreachable extends RuntimeException {

  private static final long serialVersionUID = 1L;

  IdentityServerUnreachable(String message) {
    super(message);
  }
}
