package de.devcafe.tokenhandler.login;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.OAuth2RefreshToken;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.StreamUtils;
import org.springframework.web.client.RestClient;

/**
 * Revokes refresh tokens at the identity server (RFC 7009), which Spring Security does not offer (REQ-042). It uses the
 * connection of the library, that is with timeout, without redirects and with certificate verification.
 *
 * <p>It never fails: the local session has already ended, and an unreachable identity server must not change that
 * (REQ-043). A failure only leaves a warning. There is no retry.
 */
class Revocation {

  private static final Logger LOG = LoggerFactory.getLogger(Revocation.class);

  private final RestClient calls;

  Revocation(IdentityServerConnection connection) {
    this.calls = RestClient.builder().requestFactory(connection.requests()).build();
  }

  /** @param token refresh token that no session holds any more, or {@code null} */
  void revoke(ClientRegistration registration, OAuth2RefreshToken token) {
    if (token == null) {
      return;
    }
    try {
      var status = send(registration, token);
      if (!status.is2xxSuccessful()) {
        failed("status " + status.value());
      }
    } catch (RuntimeException e) {
      // Only the class: messages can name the response or the request with the token (NFR-016).
      failed(NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName());
    }
  }

  private HttpStatusCode send(ClientRegistration registration, OAuth2RefreshToken token) {
    // Checked for HTTPS together with the other endpoints when the metadata was loaded.
    var endpoint = registration.getProviderDetails().getConfigurationMetadata().get("revocation_endpoint");
    if (endpoint == null) {
      throw new IllegalStateException("No revocation endpoint");
    }
    var form = new LinkedMultiValueMap<String, String>();
    form.add("token", token.getTokenValue());
    form.add("token_type_hint", "refresh_token");
    var basic = ClientAuthenticationMethod.CLIENT_SECRET_BASIC.equals(registration.getClientAuthenticationMethod());
    // Proof of the client as at the token endpoint: otherwise anybody holding a token could revoke it in our name.
    if (!basic) {
      form.add("client_id", registration.getClientId());
      form.add("client_secret", registration.getClientSecret());
    }
    return calls.post()
        .uri(URI.create(endpoint.toString()))
        .headers(h -> {
          if (basic) {
            // Form encoded before Base64 (RFC 6749 2.3.1).
            h.setBasicAuth(encoded(registration.getClientId()), encoded(registration.getClientSecret()));
          }
        })
        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
        .body(form)
        .exchange((request, response) -> {
          // Reading to the end makes a stalled response a failure; the timeout of the connection limits it.
          StreamUtils.drain(response.getBody());
          return response.getStatusCode();
        });
  }

  private static String encoded(String value) {
    return URLEncoder.encode(value, StandardCharsets.UTF_8);
  }

  private static void failed(String reason) {
    LOG.warn("Revoking the refresh token failed: {}. It stays valid at the identity server until it expires.", reason);
  }
}
