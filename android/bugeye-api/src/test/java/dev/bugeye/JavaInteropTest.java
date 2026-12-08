package dev.bugeye;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import dev.bugeye.events.EventDelivery;
import dev.bugeye.flags.Flag;
import dev.bugeye.links.DevLink;
import dev.bugeye.tools.FormResult;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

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
        Bugeye.registerInfo("user-id", "User ID", () -> "u_48213");
        Bugeye.registerInfo("push-token", "Push token", "Account", true, () -> null);
        Bugeye.registerAction("log-out", "Log out", "Account", "Log out?", true, () -> "Logged out");
        Bugeye.registerChoice("env", "Environment", Arrays.asList("Prod", "Staging"), () -> "Prod", option -> { });
        Bugeye.registerForm("reschedule", "Reschedule order", form -> {
            form.text("orderId", "Order ID");
            form.number("days", "Days", true);
            form.choice("type", "Type", Arrays.asList("A", "B"));
            form.toggle("rush", "Rush");
            form.date("on", "On");
            form.dateTime("at", "At");
            form.onSubmit(values -> FormResult.success("Moved"));
        });
        Bugeye.registerCallAction("reschedule-call", "Reschedule", "reschedule", call -> true, call -> properties.isEmpty() ? Collections.emptyMap() : Collections.singletonMap("orderId", "42"));
        Bugeye.registerSessionData("cart", "Cart", () -> "{}");
        Bugeye.unregisterTool("cart");
        assertFalse(FormResult.error("Not found").getBody() != null);
        assertFalse(Bugeye.getVersion().isEmpty());
        assertFalse(Bugeye.isInstalled());
    }
}
