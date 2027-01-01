package de.devcafe.tokenhandler.store;

import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Cleans up at fixed intervals, independent of requests. Spring calls {@link #close} when the context is closed.
 */
public class Cleaner implements AutoCloseable {

  private static final Logger LOG = LoggerFactory.getLogger(Cleaner.class);

  private final ScheduledExecutorService tick = Executors.newSingleThreadScheduledExecutor(task -> {
    var thread = new Thread(task, "token-handler-cleanup");
    thread.setDaemon(true);
    return thread;
  });

  public Cleaner(Duration interval, Runnable task) {
    tick.scheduleWithFixedDelay(() -> safe(task), interval.toNanos(), interval.toNanos(), TimeUnit.NANOSECONDS);
  }

  // An exception would otherwise silently end all further runs. Log only the type: messages could contain values from
  // the store (NFR-016).
  private static void safe(Runnable task) {
    try {
      task.run();
    } catch (RuntimeException e) {
      LOG.warn("Cleanup failed: {}", e.getClass().getSimpleName());
    }
  }

  public boolean ended() {
    return tick.isShutdown();
  }

  @Override
  public void close() {
    tick.shutdownNow();
  }
}
