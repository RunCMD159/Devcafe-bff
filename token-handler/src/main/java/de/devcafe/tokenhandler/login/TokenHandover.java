package de.devcafe.tokenhandler.login;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;

/**
 * Passes the tokens of the login on to {@link LoginSuccess} only within the request. The Spring stores would keep a
 * copy next to the session that neither expiry nor logout removes (REQ-029).
 */
class TokenHandover implements OAuth2AuthorizedClientRepository {

  private static final String ATTRIBUTE = TokenHandover.class.getName();

  @Override
  @SuppressWarnings("unchecked")
  public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(String registration, Authentication authentication,
      HttpServletRequest request) {
    return (T) request.getAttribute(ATTRIBUTE);
  }

  @Override
  public void saveAuthorizedClient(OAuth2AuthorizedClient client, Authentication authentication,
      HttpServletRequest request, HttpServletResponse response) {
    request.setAttribute(ATTRIBUTE, client);
  }

  @Override
  public void removeAuthorizedClient(String registration, Authentication authentication, HttpServletRequest request,
      HttpServletResponse response) {
    request.removeAttribute(ATTRIBUTE);
  }
}
