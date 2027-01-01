package de.devcafe.tokenhandler.testserver;

/**
 * An answered call, for assertions. Deliberately contains no tokens, codes or secrets, so that none of them end up in
 * test output (NFR-016).
 *
 * @param grantType {@code grant_type} at the token endpoint, otherwise {@code null}
 * @param proof how the client authenticated at the token or revocation endpoint
 * @param refreshTokenNumber sequence number (from 1) of the presented refresh token, {@code null} if none or unknown
 * @param status HTTP status, 0 if the connection ended without a response
 * @param error OAuth error code or {@code null}
 */
public record Call(Endpoint endpoint, String grantType, ClientProof proof, Integer refreshTokenNumber,
    int status, String error) {

  public enum ClientProof {
    NONE_OF_THEM,
    BASIC,
    FORM
  }
}
