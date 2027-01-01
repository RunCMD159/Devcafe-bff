package de.devcafe.tokenhandler.store;

import java.security.SecureRandom;
import java.util.Base64;

/** Ids for cookies: 256 bits from SecureRandom, so that they can neither be guessed nor predicted. */
final class Identifiers {

  private static final SecureRandom RANDOM = new SecureRandom();

  static String newId() {
    var bytes = new byte[32];
    RANDOM.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private Identifiers() {}
}
