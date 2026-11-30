package ro.upb.traveler.tourist.rewards;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/** A fake admin backend for the integration tests: answers every request with the same JSON. */
final class FakeAdminBackend implements AutoCloseable {

  /** What the fake answers. */
  record Answer(int status, String json) {
    static Answer json(String json) {
      return new Answer(200, json);
    }

    static Answer status(int status) {
      return new Answer(status, "");
    }
  }

  private volatile Function<String, Answer> handler = path -> Answer.status(404);
  private final AtomicInteger requests = new AtomicInteger();
  private final HttpServer server;

  FakeAdminBackend() {
    try {
      server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    server.createContext(
        "/",
        exchange -> {
          requests.incrementAndGet();
          Answer answer = handler.apply(exchange.getRequestURI().toString());
          byte[] body = answer.json().getBytes(StandardCharsets.UTF_8);
          exchange.getResponseHeaders().add("Content-Type", "application/json");
          exchange.sendResponseHeaders(answer.status(), body.length == 0 ? -1 : body.length);
          if (body.length > 0) {
            exchange.getResponseBody().write(body);
          }
          exchange.close();
        });
    server.start();
  }

  String url() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  void answer(Function<String, Answer> handler) {
    this.handler = handler;
  }

  int requests() {
    return requests.get();
  }

  void resetRequests() {
    requests.set(0);
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
