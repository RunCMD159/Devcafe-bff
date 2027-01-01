package de.devcafe.tokenhandler.web;

import de.devcafe.tokenhandler.AccessTokens;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

/** Foreign application that only includes the library. The controllers count what arrives at them. */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import(TestApplication.Targets.class)
class TestApplication {

  static final class SettableClock extends Clock {
    private volatile Instant now = Instant.parse("2026-12-30T08:00:00Z");

    void ahead(Duration duration) {
      now = now.plus(duration);
    }

    @Override
    public Instant instant() {
      return now;
    }

    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }
  }

  @Bean
  SettableClock tokenHandlerClock() {
    return new SettableClock();
  }

  /** A functional route, as a gateway uses it. */
  @Bean
  RouterFunction<ServerResponse> function(AccessTokens tokens, Targets targets) {
    return RouterFunctions.route().GET("/api/funktion", request -> {
      var token = tokens.validOne().getTokenValue();
      targets.arrived.incrementAndGet();
      return ServerResponse.ok().body(token);
    }).build();
  }

  @RestController
  static class Targets {
    @Autowired
    private AccessTokens tokens;

    final AtomicInteger arrived = new AtomicInteger();

    // Without stating the method: every method would arrive here.
    @RequestMapping({"/api/bestellungen", "/account", "/eigen"})
    String orders() {
      arrived.incrementAndGet();
      return "da";
    }

    @RequestMapping("/api/wer")
    String who() {
      var authentication = (SessionAuthentication) SecurityContextHolder.getContext().getAuthentication();
      return authentication.session().displayName();
    }

    @RequestMapping("/api/token")
    String token() {
      var token = tokens.validOne().getTokenValue();
      arrived.incrementAndGet();
      return token;
    }

    /** Already writes into the stream before the token is requested. */
    @RequestMapping("/api/strom")
    void stream(OutputStream from) throws IOException {
      from.write("upfront".getBytes(StandardCharsets.US_ASCII));
      var token = tokens.validOne().getTokenValue();
      from.write(token.getBytes(StandardCharsets.US_ASCII));
    }

    /** Like {@link #stream}, with a writer. */
    @RequestMapping("/api/schreiber")
    void writer(Writer from) throws IOException {
      from.write("upfront");
      from.write(tokens.validOne().getTokenValue());
    }

    /** The response is already on its way when the token is requested. */
    @RequestMapping("/api/abgeschickt")
    void committed(HttpServletResponse response) throws IOException {
      response.getWriter().write("upfront");
      response.flushBuffer();
      tokens.validOne();
    }

    @RequestMapping("/api/spaeter")
    Callable<String> later() {
      return () -> "da";
    }

    @RequestMapping("/api/zwischenspeicherbar")
    ResponseEntity<String> cacheable() {
      return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic()).body("da");
    }

    @RequestMapping("/api/kaputt")
    String broken() {
      throw new IllegalStateException("Intentional error in the test");
    }
  }
}
