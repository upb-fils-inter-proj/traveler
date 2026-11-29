package ro.upb.traveler.tourist.attractions;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/** A small HTTP server for the tests: a fake admin backend or a fake S3 endpoint. */
final class StubServer implements AutoCloseable {

  /** What the stub answers. */
  record Answer(int status, String contentType, byte[] body) {
    static Answer json(String json) {
      return new Answer(
          200, "application/json", json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    static Answer status(int status) {
      return new Answer(status, "text/plain", new byte[0]);
    }
  }

  /** The path of the request (with the query) to the answer. */
  private volatile Function<String, Answer> handler = path -> Answer.status(404);

  private final AtomicInteger requests = new AtomicInteger();
  private final HttpServer server;

  StubServer() {
    try {
      server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    server.createContext(
        "/",
        exchange -> {
          requests.incrementAndGet();
          String path = exchange.getRequestURI().toString();
          Answer answer = handler.apply(path);
          exchange.getResponseHeaders().add("Content-Type", answer.contentType());
          boolean head = "HEAD".equals(exchange.getRequestMethod());
          exchange.sendResponseHeaders(
              answer.status(), head ? -1 : answer.body().length == 0 ? -1 : answer.body().length);
          if (!head && answer.body().length > 0) {
            exchange.getResponseBody().write(answer.body());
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
