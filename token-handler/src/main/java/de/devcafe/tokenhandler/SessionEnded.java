package de.devcafe.tokenhandler;

/** There is no session (any more), the request is not authenticated. Without cause and without values (NFR-016). */
public class SessionEnded extends RuntimeException {

  private static final long serialVersionUID = 1L;

  private final boolean deleteCookie;

  /**
   * @param deleteCookie only if the library has just ended the session itself. If it was already gone, for example
   * through a new login, deleting would otherwise hit the new cookie.
   */
  public SessionEnded(boolean deleteCookie) {
    super("No valid session");
    this.deleteCookie = deleteCookie;
  }

  public boolean deleteCookie() {
    return deleteCookie;
  }
}
