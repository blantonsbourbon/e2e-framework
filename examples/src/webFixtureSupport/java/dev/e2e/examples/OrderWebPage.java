package dev.e2e.examples;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Route;
import dev.e2e.junit.CaseContext;
import dev.e2e.web.WebSession;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

/** Case-local order page object. The actual browser creates and downloads the business file. */
public final class OrderWebPage {
    public static final String WEB_STEP = "Web generates business order file";
    public static final String DESKTOP_STEP = "Desktop imports the same business order file";
    private static final String URL = "https://fixture.e2e.test/orders";
    private static final String HTML = """
            <!doctype html><meta charset="utf-8"><title>Order export fixture</title>
            <label>Order ID <input aria-label="Order ID"></label>
            <label>Customer <input aria-label="Customer"></label>
            <button id="export">Export order</button><output></output>
            <script>
            document.querySelector('#export').addEventListener('click', () => {
                const order = {orderId: document.querySelector('[aria-label="Order ID"]').value,
                               customer: document.querySelector('[aria-label="Customer"]').value};
                const link = document.createElement('a');
                link.href = URL.createObjectURL(new Blob([JSON.stringify(order)], {type: 'application/json;charset=utf-8'}));
                link.download = 'order.json';
                link.click();
                document.querySelector('output').textContent = 'Order ready:' + order.orderId + ':' + order.customer;
            });
            </script>
            """;
    private final Page page;
    private OrderWebPage(Page page) { this.page = page; }

    /** Core provider lookup is lazy and creates a fresh case-owned native browser session. */
    public static BusinessOrder generate(CaseContext context, Path destination,
                                         String orderId, String customer) throws Exception {
        var orders = new OrderWebPage(context.session(WebSession.class).page());
        orders.page.route(URL, route -> route.fulfill(new Route.FulfillOptions()
                .setContentType("text/html; charset=utf-8").setBody(HTML)));
        orders.page.navigate(URL);
        orders.page.getByLabel("Order ID").fill(orderId);
        orders.page.getByLabel("Customer").fill(customer);
        var download = orders.page.waitForDownload(() -> orders.page.getByText("Export order").click());
        Path file = destination.toAbsolutePath().normalize();
        Files.createDirectories(file.getParent());
        download.saveAs(file);
        assertThat(orders.page.locator("output")).hasText("Order ready:" + orderId + ":" + customer);
        // Read the browser-produced bytes, rather than rebuilding the contract in Java.
        var json = new ObjectMapper().readTree(Files.readString(file, StandardCharsets.UTF_8));
        if (!json.isObject() || !json.path("orderId").isTextual() || json.path("orderId").asText().isBlank()
                || !json.path("customer").isTextual() || json.path("customer").asText().isBlank())
            throw new AssertionError("Browser download must contain a nonblank orderId and customer");
        return new BusinessOrder(file, json.path("orderId").asText(), json.path("customer").asText());
    }
    /** Optional consumer override for a provisioned browser outside Playwright's normal cache. */
    public static Map<String,Object> browserOptions() {
        var options = new HashMap<String,Object>();
        options.put("run.target", "web");
        String executable = System.getProperty("e2e.acceptance.browserExecutable");
        if (executable != null) options.put("web.options", Map.of("executablePath", Path.of(executable)));
        return options;
    }
    public record BusinessOrder(Path file, String orderId, String customer) {}
}
