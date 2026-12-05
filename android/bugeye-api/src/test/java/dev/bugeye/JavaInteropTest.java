package dev.bugeye;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import dev.bugeye.events.EventDelivery;
import dev.bugeye.flags.Flag;
import dev.bugeye.links.DevLink;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

/**
 * Compile-checks the API from Java: no {@code INSTANCE}, no Kotlin-only types, defaults reachable
 * through overloads. The assertions are secondary; the point is that this file compiles.
 */
public class JavaInteropTest {

    @Test
    public void facadeIsCallableFromJava() {
        BugeyeConfig config = new BugeyeConfig.Builder()
                .accent(0xFF2DD4BF)
                .badgeText("QA")
                .showBubble(false)
                .openOnShake(false)
                .build();
        assertEquals("QA", config.getBadgeText());
        Bugeye.configure(config);

        Flag flag = new Flag("java_interop_flag", "Java flag", "Set from Java.", false);
        Bugeye.registerFlags(flag);
        assertFalse(Bugeye.isEnabled(flag.getKey()));
        assertFalse(Bugeye.isEnabled("java_interop_flag"));

        Bugeye.setLinks(Collections.singletonList(new DevLink("Home", "app://home")));
        AutoCloseable registration = Bugeye.addFlagsListener(enabledKeys -> { });
        try {
            registration.close();
        } catch (Exception e) {
            throw new AssertionError(e);
        }

        Map<String, Object> properties = new HashMap<>();
        properties.put("plan", "pro");
        Bugeye.logEvent("opened");
        Bugeye.logEvent("opened", properties);
        Bugeye.logEvent("opened", properties, "ui", "app", properties, Collections.singletonList(new EventDelivery("analytics")));
        Bugeye.setGlobalProperties(properties);
        Bugeye.logError(new IllegalStateException("handled"));
        Bugeye.leaveBreadcrumb("tapped");
        Bugeye.open();
        Bugeye.setFlag("java_interop_flag", true);
        Bugeye.close();
        assertFalse(Bugeye.getVersion().isEmpty());
        assertFalse(Bugeye.isInstalled());
    }
}
