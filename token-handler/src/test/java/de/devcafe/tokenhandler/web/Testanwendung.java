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

/** Fremde Anwendung, die nur die Library einbindet. Die Controller zählen, was bei ihnen ankommt. */
@SpringBootConfiguration
@EnableAutoConfiguration
@Import(Testanwendung.Ziele.class)
class Testanwendung {

  static final class Stelluhr extends Clock {
    private volatile Instant jetzt = Instant.parse("2026-12-30T08:00:00Z");

    void vor(Duration dauer) {
      jetzt = jetzt.plus(dauer);
    }

    @Override
    public Instant instant() {
      return jetzt;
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
  Stelluhr tokenHandlerUhr() {
    return new Stelluhr();
  }

  /** Eine funktionale Route, wie sie ein Gateway benutzt. */
  @Bean
  RouterFunction<ServerResponse> funktion(AccessTokens tokens, Ziele ziele) {
    return RouterFunctions.route().GET("/api/funktion", anfrage -> {
      var token = tokens.gueltiges().getTokenValue();
      ziele.angekommen.incrementAndGet();
      return ServerResponse.ok().body(token);
    }).build();
  }

  @RestController
  static class Ziele {
    @Autowired
    private AccessTokens tokens;

    final AtomicInteger angekommen = new AtomicInteger();

    // Ohne Angabe der Methode: Jede Methode käme hier an.
    @RequestMapping({"/api/bestellungen", "/konto", "/eigen"})
    String bestellungen() {
      angekommen.incrementAndGet();
      return "da";
    }

    @RequestMapping("/api/wer")
    String wer() {
      var anmeldung = (SitzungsAnmeldung) SecurityContextHolder.getContext().getAuthentication();
      return anmeldung.sitzung().anzeigename();
    }

    @RequestMapping("/api/token")
    String token() {
      var token = tokens.gueltiges().getTokenValue();
      angekommen.incrementAndGet();
      return token;
    }

    /** Schreibt schon in den Strom, bevor das Token verlangt wird. */
    @RequestMapping("/api/strom")
    void strom(OutputStream aus) throws IOException {
      aus.write("vorab".getBytes(StandardCharsets.US_ASCII));
      var token = tokens.gueltiges().getTokenValue();
      aus.write(token.getBytes(StandardCharsets.US_ASCII));
    }

    /** Wie {@link #strom}, mit einem Writer. */
    @RequestMapping("/api/schreiber")
    void schreiber(Writer aus) throws IOException {
      aus.write("vorab");
      aus.write(tokens.gueltiges().getTokenValue());
    }

    /** Die Antwort ist schon unterwegs, wenn das Token verlangt wird. */
    @RequestMapping("/api/abgeschickt")
    void abgeschickt(HttpServletResponse antwort) throws IOException {
      antwort.getWriter().write("vorab");
      antwort.flushBuffer();
      tokens.gueltiges();
    }

    @RequestMapping("/api/spaeter")
    Callable<String> spaeter() {
      return () -> "da";
    }

    @RequestMapping("/api/zwischenspeicherbar")
    ResponseEntity<String> zwischenspeicherbar() {
      return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic()).body("da");
    }

    @RequestMapping("/api/kaputt")
    String kaputt() {
      throw new IllegalStateException("Absichtlicher Fehler im Test");
    }
  }
}
