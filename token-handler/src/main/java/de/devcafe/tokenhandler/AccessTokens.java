package de.devcafe.tokenhandler;

import org.springframework.security.oauth2.core.OAuth2AccessToken;

/**
 * Provides the access token for the session of the current request, for example to a gateway that passes it on. The
 * library provides the bean. Tokens are only refreshed when an application asks here (REQ-038).
 *
 * <p>To be called on the request thread, behind the filter chain of the library. The application does not need to
 * handle the two exceptions: from a controller or a {@code RouterFunction} the library answers them itself, before any
 * {@code @ExceptionHandler} of the application.
 */
public interface AccessTokens {

  /**
   * @return an access token that is not about to expire: it is refreshed from 10 seconds of remaining lifetime, for
   * tokens with a lifetime below 20 seconds from half of it. If the identity server itself issues a shorter one, it is
   * returned as is. Without a stated lifetime, 60 seconds apply.
   * @throws SessionEnded if there is no session (any more); response 401
   * @throws AccessTokenUnavailable if refreshing is not possible right now; response 503, the session remains
   */
  OAuth2AccessToken validOne();
}
