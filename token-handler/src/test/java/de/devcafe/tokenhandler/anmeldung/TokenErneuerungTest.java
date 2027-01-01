package de.devcafe.tokenhandler.anmeldung;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.devcafe.tokenhandler.SitzungBeendet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TokenErneuerungTest {

  @Test
  @DisplayName("REQ-038: Ohne Session der Anfrage gibt es kein Access Token")
  void ohneSitzung() {
    var tokens = new TokenErneuerung(null, new IdentityServerVerbindung(null));

    assertThatThrownBy(tokens::gueltiges).isInstanceOf(SitzungBeendet.class);
  }
}
