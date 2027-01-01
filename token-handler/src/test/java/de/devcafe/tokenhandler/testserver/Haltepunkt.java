package de.devcafe.tokenhandler.testserver;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Hält alle Anfragen eines Endpunkts fest, bevor sie verarbeitet werden. Ohne {@link #gibFrei} hängt der Endpunkt, bis
 * der Server zurückgesetzt, gestoppt oder geschlossen wird; dann endet die Verbindung ohne Antwort.
 */
public final class Haltepunkt {

  private final Semaphore eingetroffen = new Semaphore(0);
  private final CountDownLatch offen = new CountDownLatch(1);
  private final Consumer<Haltepunkt> beimFreigeben;
  private volatile boolean verarbeiten;
  volatile boolean nurRefresh;

  Haltepunkt(Consumer<Haltepunkt> beimFreigeben) {
    this.beimFreigeben = beimFreigeben;
  }

  /**
   * Wartet, bis so viele weitere Anfragen eingetroffen sind. Jede Anfrage zählt nur für einen erfolgreichen Aufruf.
   *
   * @return {@code false}, wenn die Zeit abgelaufen ist
   */
  public boolean warteAufAnfragen(int anzahl, Duration hoechstens) throws InterruptedException {
    return eingetroffen.tryAcquire(anzahl, hoechstens.toNanos(), TimeUnit.NANOSECONDS);
  }

  /** Verarbeitet die angehaltenen Anfragen normal; neue Anfragen werden nicht mehr angehalten. */
  public void gibFrei() {
    beimFreigeben.accept(this);
    oeffne(true);
  }

  void verwirf() {
    oeffne(false);
  }

  /** @return ob die Anfrage verarbeitet werden soll */
  boolean halte() {
    eingetroffen.release();
    try {
      offen.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
    return verarbeiten;
  }

  private synchronized void oeffne(boolean mitVerarbeitung) {
    if (offen.getCount() > 0) {
      verarbeiten = mitVerarbeitung;
      offen.countDown();
    }
  }
}
