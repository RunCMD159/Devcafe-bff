package de.devcafe.tokenhandler.ablage;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Räumt in festen Abständen auf, unabhängig von Anfragen. Spring ruft beim Schließen des Kontexts {@link #close} auf.
 */
public class Aufraeumer implements AutoCloseable {

  private static final Logger LOG = LoggerFactory.getLogger(Aufraeumer.class);

  private final ScheduledExecutorService takt = Executors.newSingleThreadScheduledExecutor(aufgabe -> {
    var faden = new Thread(aufgabe, "token-handler-aufraeumen");
    faden.setDaemon(true);
    return faden;
  });

  public Aufraeumer(Duration intervall, Runnable aufgabe) {
    takt.scheduleWithFixedDelay(() -> sicher(aufgabe), intervall.toNanos(), intervall.toNanos(), TimeUnit.NANOSECONDS);
  }

  // Eine Ausnahme beendete sonst still alle weiteren Läufe. Nur die Art protokollieren: Meldungen könnten Werte aus der
  // Ablage enthalten (NFR-016).
  private static void sicher(Runnable aufgabe) {
    try {
      aufgabe.run();
    } catch (RuntimeException e) {
      LOG.warn("Aufräumen fehlgeschlagen: {}", e.getClass().getSimpleName());
    }
  }

  public boolean beendet() {
    return takt.isShutdown();
  }

  @Override
  public void close() {
    takt.shutdownNow();
  }
}
