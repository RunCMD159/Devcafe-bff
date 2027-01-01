package de.devcafe.tokenhandler.login;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Map;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.ClientRegistrations;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * The client registration of the library. It loads the metadata of the identity server only at the first login, not at
 * startup: the server does not have to be reachable by then. Only a success is kept.
 *
 * <p>It is deliberately not a bean: otherwise Spring Boot would create a second store for tokens.
 */
public class Registration implements ClientRegistrationRepository {

  public static final String ID = "token-handler";

  private final String issuer;
  private final String clientId;
  private final String clientSecret;
  private final String redirectUri;
  private final List<String> scopes;
  private final RestClient retrieval;
  // Without a lock: concurrent first logins load twice at worst instead of waiting for each other.
  private volatile ClientRegistration loaded;

  public Registration(String issuer, String clientId, String clientSecret, String redirectUri, List<String> scopes,
      IdentityServerConnection connection) {
    this.issuer = issuer;
    this.clientId = clientId;
    this.clientSecret = clientSecret;
    this.redirectUri = redirectUri;
    this.scopes = scopes;
    this.retrieval = RestClient.builder().requestFactory(connection.requests()).build();
  }

  @Override
  public ClientRegistration findByRegistrationId(String id) {
    if (!ID.equals(id)) {
      return null;
    }
    var known = loaded;
    if (known == null) {
      known = load();
      loaded = known;
    }
    return known;
  }

  private ClientRegistration load() {
    Map<String, Object> metadata;
    try {
      var response = retrieval.get()
          .uri(URI.create(issuer.replaceAll("/$", "") + "/.well-known/openid-configuration"))
          .retrieve()
          .toEntity(new ParameterizedTypeReference<Map<String, Object>>() {});
      // A redirect is not a response either: it is not followed.
      metadata = response.getStatusCode().is2xxSuccessful() ? response.getBody() : null;
    } catch (RestClientException e) {
      // Only the class of the cause, so that for example a certificate problem can be told apart from a stopped server.
      // Its message can contain the address or parts of the response (NFR-016).
      throw new IdentityServerUnreachable("Identity server unreachable ("
          + NestedExceptionUtils.getMostSpecificCause(e).getClass().getSimpleName() + ")");
    }
    if (metadata == null) {
      throw invalid();
    }
    validate(metadata, issuer);
    var proof = clientProof(metadata);
    try {
      return ClientRegistrations.fromOidcConfiguration(metadata)
          .registrationId(ID)
          .clientId(clientId)
          .clientSecret(clientSecret)
          .clientAuthenticationMethod(proof)
          .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
          // Exactly the configured address, never derived from the request (REQ-025).
          .redirectUri(redirectUri)
          .scope(scopes)
          .userNameAttributeName("sub")
          // The name is in the ID token; this saves a call with the access token.
          .userInfoUri(null)
          .clientSettings(ClientRegistration.ClientSettings.builder().requireProofKey(true).build())
          .build();
    } catch (RuntimeException e) {
      throw invalid();
    }
  }

  /**
   * The issuer must be the configured one character by character, otherwise a foreign party would determine the
   * endpoints. Every endpoint needs HTTPS: code, tokens and client secret go through them.
   */
  static void validate(Map<String, Object> metadata, String issuer) {
    if (!issuer.equals(metadata.get("issuer"))
        || !metadata.keySet().containsAll(List.of("authorization_endpoint", "token_endpoint", "jwks_uri"))
        || !metadata.entrySet().stream()
            .filter(a -> a.getKey().endsWith("_endpoint") || a.getKey().equals("jwks_uri"))
            .allMatch(a -> https(a.getValue()))) {
      throw invalid();
    }
  }

  /**
   * The client always authenticates with its secret: preferably with Basic, otherwise in the form. Never without proof
   * and with no other method. Without a statement, Basic applies according to OpenID Connect Discovery.
   */
  private static ClientAuthenticationMethod clientProof(Map<String, Object> metadata) {
    var offered = metadata.getOrDefault("token_endpoint_auth_methods_supported", List.of("client_secret_basic"));
    if (offered instanceof List<?> method) {
      for (var possible : List.of(ClientAuthenticationMethod.CLIENT_SECRET_BASIC,
          ClientAuthenticationMethod.CLIENT_SECRET_POST)) {
        if (method.contains(possible.getValue())) {
          return possible;
        }
      }
    }
    throw invalid();
  }

  private static boolean https(Object value) {
    try {
      var address = new URI(String.valueOf(value));
      return "https".equalsIgnoreCase(address.getScheme()) && address.getHost() != null;
    } catch (URISyntaxException e) {
      return false;
    }
  }

  private static IdentityServerUnreachable invalid() {
    return new IdentityServerUnreachable("Metadata of the identity server invalid");
  }
}
