package de.devcafe.tokenhandler.testserver;

/** A single defect of newly issued ID tokens; everything else about them stays correct. */
public enum IdTokenFlaw {
  /** Signed with a key that is not published, under the key id of the published one. */
  FOREIGN_KEY,
  /** Issued for another client ({@code aud}). */
  FOREIGN_AUDIENCE,
  /** Carries another {@code nonce} than the authorization request. */
  WRONG_NONCE,
  /** Expired five minutes ago, beyond any tolerated clock difference. */
  EXPIRED
}
