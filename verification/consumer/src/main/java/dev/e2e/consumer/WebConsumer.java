package dev.e2e.consumer;

import dev.e2e.core.CaseConfig;
import dev.e2e.core.ConfigKeys;
import dev.e2e.core.RunTarget;
import dev.e2e.junit.E2eExtension;
import dev.e2e.web.WebSession;
import io.qameta.allure.Allure;

/** Loads published public APIs without creating sessions or installing a Desktop binary. */
public final class WebConsumer {
    public static void main(String[] args) throws Exception {
        if (CaseConfig.defaults().get(ConfigKeys.RUN_TARGET) != RunTarget.WEB) throw new AssertionError("Web default");
        E2eExtension.builder().build();
        if (!WebSession.class.getName().equals("dev.e2e.web.WebSession")) throw new AssertionError("Web API");
        if (Allure.getLifecycle() == null) throw new AssertionError("Allure lifecycle");
        if (WebConsumer.class.getClassLoader().getResource("dev/e2e/desktop/DesktopSession.class") != null)
            throw new AssertionError("Web-only classpath includes Desktop");
        System.out.println("Published Web/Core/JUnit/Allure APIs loaded; Desktop absent");
    }
}
