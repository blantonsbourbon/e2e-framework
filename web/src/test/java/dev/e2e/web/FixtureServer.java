package dev.e2e.web;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/**
 * Tiny loopback HTTP fixture (JDK {@code com.sun.net.httpserver}) so web tests
 * exercise a real browser against a real origin — cookies and localStorage
 * behave exactly as in production — with no external network dependency.
 */
final class FixtureServer implements AutoCloseable {

    private static final String PAGE = """
            <!doctype html>
            <html><head><title>e2e fixture</title></head><body>
            <h1 id="title">fixture</h1>
            <input id="name" type="text" />
            <button id="save">Save</button>
            <div id="out"></div>
            <script>
              document.getElementById('save').addEventListener('click', () => {
                const v = document.getElementById('name').value;
                localStorage.setItem('marker', v);
                document.cookie = 'marker=' + v + ';path=/';
                document.getElementById('out').textContent = 'saved:' + v;
              });
            </script>
            </body></html>
            """;

    private final HttpServer server;

    private FixtureServer(HttpServer server) {
        this.server = server;
    }

    static FixtureServer start() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = PAGE.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        return new FixtureServer(server);
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
