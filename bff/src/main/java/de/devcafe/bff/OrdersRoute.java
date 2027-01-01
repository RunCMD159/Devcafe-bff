package de.devcafe.bff;

import static org.springframework.cloud.gateway.server.mvc.filter.BeforeFilterFunctions.uri;
import static org.springframework.cloud.gateway.server.mvc.handler.GatewayRouterFunctions.route;
import static org.springframework.cloud.gateway.server.mvc.handler.HandlerFunctions.http;
import static org.springframework.web.servlet.function.RequestPredicates.GET;
import static org.springframework.web.servlet.function.RequestPredicates.path;

import de.devcafe.tokenhandler.AccessTokens;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.gateway.server.mvc.common.MvcUtils;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.HandlerFilterFunction;
import org.springframework.web.servlet.function.RequestPredicate;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * The only permitted forwarding (REQ-032). Method, path and target are fixed; everything else under {@code /api} yields
 * 404, so the access token never reaches a target chosen by the caller (REQ-035). Session and CSRF header are checked
 * before by the filter chain of the library (REQ-033).
 */
@Configuration(proxyBeanMethods = false)
class OrdersRoute {

  private static final Logger LOG = LoggerFactory.getLogger(OrdersRoute.class);
  private static final String ORDERS = "/api/bestellungen";
  // Far above what the order list needs; bounds the memory one response of the API can take.
  private static final int MAX_BODY = 1024 * 1024;

  @Bean
  RouterFunction<ServerResponse> api(BffProperties properties, AccessTokens tokens) {
    return route("orders")
        .route(GET(ORDERS).and(literally(ORDERS)), http())
        .before(uri(properties.orderApi()))
        .filter(forwardWithToken(tokens))
        .build()
        .andRoute(path("/api/**"), request -> {
          // Without method and path: both are determined by the caller (NFR-016).
          LOG.warn("Rejected a request to a target that is not allowed.");
          return problem(HttpStatus.NOT_FOUND);
        });
  }

  // Path patterns compare decoded segments, so "%62estellungen" would match as well. Only the literal spelling is
  // allowed (REQ-035).
  private static RequestPredicate literally(String path) {
    return request -> {
      var servlet = request.servletRequest();
      return servlet.getRequestURI().equals(servlet.getContextPath() + path);
    };
  }

  private static HandlerFilterFunction<ServerResponse, ServerResponse> forwardWithToken(AccessTokens tokens) {
    return (request, next) -> {
      // Outside of the try block: the library answers its exceptions with 401 or 503 itself.
      var token = tokens.validOne().getTokenValue();
      var forwarded = ServerRequest.from(request).headers(headers -> {
        // Allow list instead of removing single headers: cookies belong to the BFF, and neither a foreign Authorization
        // header nor forwarding or conditional headers reach the API (REQ-032).
        headers.clear();
        // Fixed instead of copied: parsing an invalid value of the caller fails with an error that quotes it in the log
        // (NFR-016).
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
        headers.setBearerAuth(token);
      }).build();
      try {
        var response = next.handle(forwarded);
        var body = (InputStream) MvcUtils.getAttribute(forwarded, MvcUtils.CLIENT_RESPONSE_INPUT_STREAM_ATTR);
        try (body) {
          // Redirects are not followed, and a 401 of the API says nothing about the session (REQ-036).
          if (!response.statusCode().isSameCodeAs(HttpStatus.OK)) {
            return unusable("status " + response.statusCode().value());
          }
          // Read completely before answering: a response that stalls or breaks off must still become 502.
          var content = body.readNBytes(MAX_BODY + 1);
          if (content.length > MAX_BODY) {
            return unusable("response too large");
          }
          // A new response with the content type only: cookies, CORS permissions and internal headers of the API stay
          // behind (REQ-029, REQ-034).
          var type = response.headers().getFirst(HttpHeaders.CONTENT_TYPE);
          var result = ServerResponse.ok();
          if (type != null) {
            result.header(HttpHeaders.CONTENT_TYPE, type);
          }
          return result.body(content);
        }
      } catch (IOException | RuntimeException e) {
        // Only the type: messages can name addresses or parts of the response (NFR-016).
        return unusable(e.getClass().getSimpleName());
      }
    };
  }

  private static ServerResponse unusable(String reason) {
    LOG.warn("Order API not usable: {}", reason);
    return problem(HttpStatus.BAD_GATEWAY);
  }

  // Fixed text only: no details of the request or of the API (RFC 9457).
  private static ServerResponse problem(HttpStatus status) {
    return ServerResponse.status(status).contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .body("{\"title\":\"" + status.getReasonPhrase() + "\",\"status\":" + status.value() + "}");
  }
}
