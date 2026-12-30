package de.devcafe.tokenhandler.ablage;

import java.security.SecureRandom;
import java.util.Base64;

/** Kennungen für Cookies: 256 Bit aus SecureRandom, damit sie weder erraten noch vorhergesagt werden können. */
final class Kennungen {

  private static final SecureRandom ZUFALL = new SecureRandom();

  static String neu() {
    var bytes = new byte[32];
    ZUFALL.nextBytes(bytes);
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private Kennungen() {}
}
