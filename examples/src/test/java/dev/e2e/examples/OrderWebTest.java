package dev.e2e.examples;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.e2e.junit.*;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real browser half of the cross-end contract; no Desktop provider or native binary required. */
@Tag("browser")
class OrderWebTest {
    @RegisterExtension final E2eExtension e2e = E2eExtension.builder()
            .overrides(OrderWebPage.browserOptions()).build();
    @TempDir Path temporary;

    @ParameterizedTest(name = "{0}") @CaseId("WEB-ORDER-EXPORT")
    @CsvSource({"order-001, ORDER-001, Ada", "order-unicode, ORDER-002, 林"})
    void browserGeneratesDesktopImportContract(String key, String orderId, String customer,
                                               CaseContext context) throws Exception {
        context.step(OrderWebPage.WEB_STEP, () -> {
            var order = OrderWebPage.generate(context, temporary.resolve("order.json"), orderId, customer);
            var json = new ObjectMapper().readTree(Files.readString(order.file(), StandardCharsets.UTF_8));
            assertEquals(orderId, json.path("orderId").asText());
            assertEquals(customer, json.path("customer").asText());
            assertEquals(2, json.size());
            assertEquals(orderId, order.orderId());
            assertEquals(customer, order.customer());
        });
    }
}
