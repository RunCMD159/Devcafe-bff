package de.devcafe.tokenhandler.login;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import javax.net.ssl.SSLContext;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.http.converter.FormHttpMessageConverter;
import org.springframework.security.oauth2.client.http.OAuth2ErrorResponseErrorHandler;
import org.springframework.security.oauth2.core.endpoint.DefaultMapOAuth2AccessTokenResponseConverter;
import org.springframework.security.oauth2.core.http.converter.OAuth2AccessTokenResponseHttpMessageConverter;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClient;

/**
 * The one place for all calls of the library to the identity server: metadata (discovery), tokens and keys.
 *
 * <p>Timeout, so that a hanging identity server does not pile up requests. No redirects, so that code, tokens and
 * client secret never go to another address. Certificate and host name are always verified.
 */
public class IdentityServerConnection {

  static final Duration TIMEOUT = Duration.ofSeconds(5);

  // expires_in is only recommended (RFC 6749 5.1). 60 seconds are as short as the tokens of the demo (REQ-054): a token
  // that is in fact shorter is renewed soon, a longer one only more often than necessary.
  private static final Duration DEFAULT_LIFETIME = Duration.ofSeconds(60);

  private final ClientHttpRequestFactory requests;

  /** @param trust custom trust, for example in a test, or {@code null} for the truststore of the JVM */
  public IdentityServerConnection(SSLContext trust) {
    var construction = HttpClient.newBuilder().connectTimeout(TIMEOUT).followRedirects(HttpClient.Redirect.NEVER);
    if (trust != null) {
      construction.sslContext(trust);
    }
    var factory = new JdkClientHttpRequestFactory(construction.build());
    factory.setReadTimeout(TIMEOUT);
    requests = factory;
  }

  public ClientHttpRequestFactory requests() {
    return requests;
  }

  /** Client for the token endpoint, both for redeeming the code and for the refresh. */
  RestClient tokenRetrieval() {
    return RestClient.builder()
        .requestFactory(requests)
        .configureMessageConverters(c -> c
            .addCustomConverter(new FormHttpMessageConverter())
            .addCustomConverter(tokenResponse()))
        .defaultStatusHandler(new ErrorStatus())
        .build();
  }

  private static OAuth2AccessTokenResponseHttpMessageConverter tokenResponse() {
    var standard = new DefaultMapOAuth2AccessTokenResponseConverter();
    var converter = new OAuth2AccessTokenResponseHttpMessageConverter();
    converter.setAccessTokenResponseConverter(metadata -> standard.convert(withLifetime(metadata)));
    return converter;
  }

  // Without a usable expires_in Spring assumes 1 second, and every request would trigger a refresh.
  private static Map<String, Object> withLifetime(Map<String, Object> metadata) {
    try {
      if (Long.parseLong(String.valueOf(metadata.get("expires_in"))) > 0) {
        return metadata;
      }
    } catch (NumberFormatException e) {
      // Missing or not a number: as below.
    }
    var added = new HashMap<>(metadata);
    added.put("expires_in", DEFAULT_LIFETIME.toSeconds());
    return added;
  }

  // Spring reads only an OAuth error from every error response and loses the status. A 5xx stays recognisable here: it
  // is a disruption and says nothing about code or refresh token (REQ-041), even if the body claims otherwise.
  private static final class ErrorStatus extends OAuth2ErrorResponseErrorHandler {
    @Override
    public void handleError(URI address, HttpMethod methode, ClientHttpResponse response) throws IOException {
      if (response.getStatusCode().is5xxServerError()) {
        throw new HttpServerErrorException(response.getStatusCode());
      }
      super.handleError(address, methode, response);
    }
  }
}
