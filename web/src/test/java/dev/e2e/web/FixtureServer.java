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
 *
 * <p>Routes (ticket #7 — deterministic interaction fixtures):
 * <ul>
 *   <li>{@code /} — index with heading, text form writing
 *       localStorage/cookie/{@code #out}, link to {@code /about}</li>
 *   <li>{@code /about} — second deterministic page</li>
 *   <li>{@code /iframe} — page embedding {@code <iframe src="/frame-content">}
 *       whose document carries {@code #frame-marker}</li>
 *   <li>{@code /popup} — page whose button {@code window.open}s
 *       {@code /popup-target} (new page/popup in the same context)</li>
 *   <li>{@code /upload} — file input; JS reads the picked file and writes
 *       {@code name|size|content} into {@code #upload-result}</li>
 *   <li>{@code /download} — link that downloads {@code /files/payload.txt}
 *       served with {@code Content-Disposition: attachment}</li>
 *   <li>{@code /delayed} — {@code #late} element inserted by a page timer
 *       ~500ms after load; tests assert it with Playwright's conditional
 *       waits (no fixed sleeps)</li>
 * </ul>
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

    private static final String ABOUT = """
            <!doctype html>
            <html><head><title>about</title></head><body>
            <h1 id="about-title">about the fixture</h1>
            <p id="about-body">deterministic about content</p>
            </body></html>
            """;

    private static final String IFRAME = """
            <!doctype html>
            <html><head><title>iframe host</title></head><body>
            <h1 id="title">iframe host</h1>
            <iframe id="frame" src="/frame-content"></iframe>
            </body></html>
            """;

    private static final String FRAME_CONTENT = """
            <!doctype html>
            <html><head><title>frame</title></head><body>
            <p id="frame-marker">inside the iframe</p>
            </body></html>
            """;

    private static final String POPUP = """
            <!doctype html>
            <html><head><title>popup host</title></head><body>
            <h1 id="title">popup host</h1>
            <button id="open-popup"
                onclick="window.open('/popup-target', 'e2e-popup')">Open</button>
            </body></html>
            """;

    private static final String POPUP_TARGET = """
            <!doctype html>
            <html><head><title>popup target</title></head><body>
            <h1 id="popup-title">popup target</h1>
            <p id="popup-marker">opened in a new page</p>
            </body></html>
            """;

    private static final String UPLOAD = """
            <!doctype html>
            <html><head><title>upload</title></head><body>
            <h1 id="title">upload</h1>
            <input id="file" type="file" />
            <div id="upload-result"></div>
            <script>
              document.getElementById('file').addEventListener('change', (e) => {
                const f = e.target.files[0];
                const reader = new FileReader();
                reader.onload = () => {
                  document.getElementById('upload-result').textContent =
                    f.name + '|' + f.size + '|' + reader.result;
                };
                reader.readAsText(f);
              });
            </script>
            </body></html>
            """;

    private static final String DOWNLOAD = """
            <!doctype html>
            <html><head><title>download</title></head><body>
            <h1 id="title">download</h1>
            <a id="dl" href="/files/payload.txt" download="payload.txt">Get file</a>
            </body></html>
            """;

    private static final String PAYLOAD = "e2e-download-payload\n";

    private static final String DELAYED = """
            <!doctype html>
            <html><head><title>delayed</title></head><body>
            <h1 id="title">delayed</h1>
            <div id="status">waiting</div>
            <script>
              // Deterministic delayed appearance: the element is inserted by a
              // page timer ~500ms after load; assertions use Playwright's
              // conditional waits — the test itself never sleeps.
              setTimeout(() => {
                const el = document.createElement('p');
                el.id = 'late';
                el.textContent = 'late content';
                document.body.appendChild(el);
                document.getElementById('status').textContent = 'ready';
              }, 500);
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
            String path = exchange.getRequestURI().getPath();
            switch (path) {
                case "/about" -> respond(exchange, ABOUT, "text/html; charset=utf-8");
                case "/iframe" -> respond(exchange, IFRAME, "text/html; charset=utf-8");
                case "/frame-content" -> respond(exchange, FRAME_CONTENT,
                        "text/html; charset=utf-8");
                case "/popup" -> respond(exchange, POPUP, "text/html; charset=utf-8");
                case "/popup-target" -> respond(exchange, POPUP_TARGET,
                        "text/html; charset=utf-8");
                case "/upload" -> respond(exchange, UPLOAD, "text/html; charset=utf-8");
                case "/download" -> respond(exchange, DOWNLOAD, "text/html; charset=utf-8");
                case "/files/payload.txt" -> {
                    exchange.getResponseHeaders().set("Content-Type",
                            "text/plain; charset=utf-8");
                    exchange.getResponseHeaders().set("Content-Disposition",
                            "attachment; filename=\"payload.txt\"");
                    respond(exchange, PAYLOAD, "text/plain; charset=utf-8");
                }
                case "/delayed" -> respond(exchange, DELAYED, "text/html; charset=utf-8");
                default -> respond(exchange, PAGE, "text/html; charset=utf-8");
            }
        });
        server.start();
        return new FixtureServer(server);
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange,
                                String body, String contentType) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
