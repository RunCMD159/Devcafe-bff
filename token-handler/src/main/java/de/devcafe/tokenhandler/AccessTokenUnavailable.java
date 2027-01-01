package de.devcafe.tokenhandler;

/**
 * The access token could not be refreshed right now; the session remains. Without cause and without values (NFR-016).
 */
public class AccessTokenUnavailable extends RuntimeException {

  private static final long serialVersionUID = 1L;

  public AccessTokenUnavailable() {
    super("Access token currently not available");
  }
}
