package de.devcafe.tokenhandler.web;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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

  @RestController
  static class Ziele {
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
