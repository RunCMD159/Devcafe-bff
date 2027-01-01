package de.devcafe.bff;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Stand-in for the order API: records what arrives and misbehaves on request. */
final class StubOrderApi {

  enum Mode {
    ORDERS, STATUS, HANG, TRICKLE, ABORT, TRUNCATED, OVERSIZED
  }

  static final String ORDERS = "[{\"nummer\":\"T-1\"}]";
  /** Stands for internals of the order API which must never reach the browser. */
  static final String INTERNAL = "internal-detail-of-the-order-api";

  record Arrived(String method, String uri, Headers headers) {}

  final List<Arrived> arrived = new CopyOnWriteArrayList<>();
  private volatile Mode mode = Mode.ORDERS;
  private volatile int status = 200;
  private volatile CountDownLatch release = new CountDownLatch(1);
  private HttpServer server;
  private final int port;

  StubOrderApi() {
    server = open(0);
    port = server.getAddress().getPort();
  }

  String address() {
    return "http://127.0.0.1:" + port;
  }

  void answer(Mode newMode) {
    mode = newMode;
  }

  void answerStatus(int newStatus) {
    mode = Mode.STATUS;
    status = newStatus;
  }

  synchronized void reset() {
    release.countDown();
    release = new CountDownLatch(1);
    mode = Mode.ORDERS;
    arrived.clear();
    if (server == null) {
      server = open(port);
    }
  }

  synchronized void stop() {
    release.countDown();
    if (server != null) {
      server.stop(0);
      server = null;
    }
  }

  private HttpServer open(int requestedPort) {
    try {
      var created = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), requestedPort), 0);
      created.setExecutor(Executors.newCachedThreadPool(task -> {
        var thread = new Thread(task, "stub-order-api");
        thread.setDaemon(true);
        return thread;
      }));
      created.createContext("/", this::handle);
      created.start();
      return created;
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private void handle(HttpExchange x) throws IOException {
    arrived.add(new Arrived(x.getRequestMethod(), x.getRequestURI().toString(), x.getRequestHeaders()));
    var waiting = release;
    var headers = x.getResponseHeaders();
    headers.set("Content-Type", "application/json");
    headers.set("Set-Cookie", "from-the-api=1");
    headers.set("Access-Control-Allow-Origin", "*");
    headers.set("Cache-Control", "public, max-age=3600");
    headers.set("X-Internal", INTERNAL);
    try (x) {
      switch (mode) {
        case ORDERS -> send(x, 200, ORDERS);
        case STATUS -> {
          headers.set("Location", "/elsewhere");
          headers.set("WWW-Authenticate", "Bearer error_description=\"" + INTERNAL + "\"");
          send(x, status, "{\"detail\":\"" + INTERNAL + "\"}");
        }
        case HANG -> waiting.await(20, TimeUnit.SECONDS);
        case TRICKLE -> {
          x.sendResponseHeaders(200, 10_000);
          for (var i = 0; i < 150 && !waiting.await(100, TimeUnit.MILLISECONDS); i++) {
            x.getResponseBody().write(' ');
            x.getResponseBody().flush();
          }
        }
        // Closing without a response aborts the connection.
        case ABORT -> { }
        case TRUNCATED -> {
          x.sendResponseHeaders(200, 10_000);
          x.getResponseBody().write('[');
          x.getResponseBody().flush();
        }
        case OVERSIZED -> send(x, 200, "x".repeat(2 * 1024 * 1024));
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static void send(HttpExchange x, int status, String content) throws IOException {
    var data = content.getBytes(StandardCharsets.UTF_8);
    x.sendResponseHeaders(status, data.length);
    x.getResponseBody().write(data);
  }
}
