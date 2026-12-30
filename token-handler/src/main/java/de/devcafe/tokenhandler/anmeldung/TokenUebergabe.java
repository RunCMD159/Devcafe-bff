package de.devcafe.tokenhandler.anmeldung;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;

/**
 * Reicht die Tokens des Logins nur innerhalb der Anfrage an {@link LoginErfolg} weiter. Die Ablagen von Spring behielten
 * eine Kopie neben der Session, die weder Ablauf noch Logout entfernt (REQ-029).
 */
class TokenUebergabe implements OAuth2AuthorizedClientRepository {

  private static final String ATTRIBUT = TokenUebergabe.class.getName();

  @Override
  @SuppressWarnings("unchecked")
  public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(String registrierung, Authentication anmeldung,
      HttpServletRequest anfrage) {
    return (T) anfrage.getAttribute(ATTRIBUT);
  }

  @Override
  public void saveAuthorizedClient(OAuth2AuthorizedClient client, Authentication anmeldung,
      HttpServletRequest anfrage, HttpServletResponse antwort) {
    anfrage.setAttribute(ATTRIBUT, client);
  }

  @Override
  public void removeAuthorizedClient(String registrierung, Authentication anmeldung, HttpServletRequest anfrage,
      HttpServletResponse antwort) {
    anfrage.removeAttribute(ATTRIBUT);
  }
}
