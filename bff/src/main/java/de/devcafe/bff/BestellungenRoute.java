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
 * Die einzige erlaubte Weiterleitung (REQ-032). Methode, Pfad und Ziel sind fest; alles andere ergibt 404, das Access
 * Token erreicht also nie ein Ziel, das der Aufrufer bestimmt (REQ-035).
 */
@Configuration
class BestellungenRoute {

  @Bean
  RouterFunction<ServerResponse> bestellungen(BffEinstellungen einstellungen, OAuth2AuthorizedClientRepository tokens) {
    return route("bestellungen")
        .GET("/api/bestellungen", http())
        .before(uri(einstellungen.bestellApi()))
        .filter(mitAccessToken(tokens))
        // Cookies setzt nur das BFF selbst.
        .after((anfrage, antwort) -> {
          antwort.headers().remove(HttpHeaders.SET_COOKIE);
          return antwort;
        })
        .build();
  }

  private static HandlerFilterFunction<ServerResponse, ServerResponse> mitAccessToken(
      OAuth2AuthorizedClientRepository tokens) {
    return (anfrage, weiter) -> {
      var anmeldung = SecurityContextHolder.getContext().getAuthentication();
      var client = tokens.loadAuthorizedClient(SicherheitsKonfiguration.REGISTRIERUNG, anmeldung,
          anfrage.servletRequest());
      var token = client == null ? null : client.getAccessToken();
      // Noch ohne Refresh (folgt mit T-033): Ein abgelaufenes Token verlässt das BFF nicht.
      if (token == null || token.getExpiresAt() == null || !Instant.now().isBefore(token.getExpiresAt())) {
        return ServerResponse.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_PROBLEM_JSON)
            .body(ProblemDetail.forStatus(HttpStatus.UNAUTHORIZED));
      }
      // Cookies gehören dem BFF, und ein mitgeschickter Authorization-Header darf weder ankommen noch das Token
      // der Session ergänzen: erst entfernen, dann setzen.
      var bereinigt = ServerRequest.from(anfrage).headers(h -> {
        h.remove(HttpHeaders.COOKIE);
        h.remove(HttpHeaders.PROXY_AUTHORIZATION);
        h.set(HttpHeaders.AUTHORIZATION, "Bearer " + token.getTokenValue());
      }).build();
      return weiter.handle(bereinigt);
    };
  }
}
