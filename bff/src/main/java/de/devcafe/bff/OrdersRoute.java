package de.devcafe.bff;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;

import java.time.Instant;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * The only permitted forwarding (REQ-032). Method, path and target are fixed; everything else yields 404, so the access
 * token never reaches a target chosen by the caller (REQ-035).
 */
@Configuration
class OrdersRoute {

  @Bean
  RouterFunction<ServerResponse> orders(BffProperties properties, OAuth2AuthorizedClientRepository tokens) {
    return route("orders")
        .GET("/api/bestellungen", http())
        .before(uri(properties.orderApi()))
        .filter(withAccessToken(tokens))
        // Only the BFF itself sets cookies.
        .after((request, response) -> {
          response.headers().remove(HttpHeaders.SET_COOKIE);
          return response;
        })
        .build();
  }

  private static HandlerFilterFunction<ServerResponse, ServerResponse> withAccessToken(
      OAuth2AuthorizedClientRepository tokens) {
    return (request, resume) -> {
      var authentication = SecurityContextHolder.getContext().getAuthentication();
      var client = tokens.loadAuthorizedClient(SecurityConfiguration.REGISTRATION, authentication,
          request.servletRequest());
      var token = client == null ? null : client.getAccessToken();
      // No refresh yet (follows with T-033): an expired token does not leave the BFF.
      if (token == null || token.getExpiresAt() == null || !Instant.now().isBefore(token.getExpiresAt())) {
        return ServerResponse.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(ProblemDetail.forStatus(HttpStatus.UNAUTHORIZED));
      }
      // Cookies belong to the BFF, and an Authorization header sent along must neither arrive nor supplement the token
      // of the session: remove first, then set.
      var sanitized = ServerRequest.from(request).headers(h -> {
        h.remove(HttpHeaders.COOKIE);
        h.remove(HttpHeaders.PROXY_AUTHORIZATION);
        h.set(HttpHeaders.AUTHORIZATION, "Bearer " + token.getTokenValue());
      }).build();
      return resume.handle(sanitized);
    };
  }
}
