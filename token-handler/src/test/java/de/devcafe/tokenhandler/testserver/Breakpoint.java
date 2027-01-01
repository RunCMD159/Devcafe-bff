package de.devcafe.tokenhandler.testserver;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Holds all requests of an endpoint before they are processed. Without {@link #releaseIt} the endpoint hangs until the
 * server is reset, stopped or closed; then the connection ends without a response.
 */
public final class Breakpoint {

  private final Semaphore arrivedCount = new Semaphore(0);
  private final CountDownLatch open = new CountDownLatch(1);
  private final Consumer<Breakpoint> onRelease;
  private volatile boolean handling;
  volatile boolean refreshOnly;

  Breakpoint(Consumer<Breakpoint> onRelease) {
    this.onRelease = onRelease;
  }

  /**
   * Waits until that many further requests have arrived. Every request counts for one successful call only.
   *
   * @return {@code false} if the time has run out
   */
  public boolean awaitRequests(int count, Duration atMost) throws InterruptedException {
    return arrivedCount.tryAcquire(count, atMost.toNanos(), TimeUnit.NANOSECONDS);
  }

  /** Processes the paused requests normally; new requests are no longer paused. */
  public void releaseIt() {
    onRelease.accept(this);
    open(true);
  }

  void discardOne() {
    open(false);
  }

  /** @return whether the request is to be processed */
  boolean hold() {
    arrivedCount.release();
    try {
      open.await();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return false;
    }
    return handling;
  }

  private synchronized void open(boolean withProcessing) {
    if (open.getCount() > 0) {
      handling = withProcessing;
      open.countDown();
    }
  }
}
