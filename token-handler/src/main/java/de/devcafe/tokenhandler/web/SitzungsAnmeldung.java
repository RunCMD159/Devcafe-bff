package de.devcafe.tokenhandler.web;

import de.devcafe.tokenhandler.Sitzung;
import java.io.Serial;
import java.util.List;
import org.springframework.security.authentication.AbstractAuthenticationToken;

/**
 * Anmeldung einer Anfrage mit gültiger Session. Späterer Code derselben Anfrage holt Kennung und Stand aus dem
 * {@code SecurityContext}, ohne die Ablage erneut zu lesen. Nach der Anfrage leert Spring Security den Kontext.
 */
public final class SitzungsAnmeldung extends AbstractAuthenticationToken {

  @Serial
  private static final long serialVersionUID = 1L;

  private final String kennung;
  private final Sitzung sitzung;

  SitzungsAnmeldung(String kennung, Sitzung sitzung) {
    super(List.of());
    this.kennung = kennung;
    this.sitzung = sitzung;
    setAuthenticated(true);
  }

  public String kennung() {
    return kennung;
  }

  /** Stand zu Beginn der Anfrage. */
  public Sitzung sitzung() {
    return sitzung;
  }

  /** Name des Benutzers beim Identity Server, unter dem Spring Security dessen Tokens führt. */
  @Override
  public Object getPrincipal() {
    return sitzung.client().getPrincipalName();
  }

  @Override
  public Object getCredentials() {
    return "";
  }

  // Der Standard gäbe den Benutzer aus, sobald Spring Security die Anmeldung protokolliert (NFR-016).
  @Override
  public String toString() {
    return "SitzungsAnmeldung";
  }
}
