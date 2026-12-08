package dev.bugeye.sample

import android.content.Context
import android.net.Uri
import dev.bugeye.Bugeye
import dev.bugeye.BugeyeIcon
import dev.bugeye.tools.FormResult
import org.json.JSONObject

/** The sample's own tools in Bugeye. Like every `bugeye-api` call, these do nothing in release builds. */
internal fun registerSampleTools(context: Context) {
    val prefs = context.getSharedPreferences("sample_tools", Context.MODE_PRIVATE)

    Bugeye.registerSection("Account", BugeyeIcon.Person)
    Bugeye.registerSection("Orders", BugeyeIcon.Cart)
    Bugeye.registerSection("App", BugeyeIcon.Settings)
    Bugeye.registerSection("Design", BugeyeIcon.Image)
    Bugeye.registerInfo(id = "user-id", title = "User ID", section = "Account") {
        prefs.getString("user", "u-2048")
    }
    Bugeye.registerInfo(id = "push-token", title = "Push token", section = "Account", secret = true) {
        "fcm:APA91bG-sample-token-9f3a"
    }
    Bugeye.registerAction(
        id = "log-out",
        title = "Log out test user",
        section = "Account",
        confirm = "Signs the test user out of the sample.",
        destructive = true,
    ) {
        prefs.edit().putString("user", null).commit()
        "Signed out"
    }

    Bugeye.registerChoice(
        id = "env",
        title = "Environment",
        options = listOf("Prod", "Staging", "Local"),
        note = "Takes effect on the next launch.",
        current = { prefs.getString("env", "Prod") },
    ) { option ->
        prefs.edit().putString("env", option).apply()
    }

    Bugeye.registerForm(id = "reschedule", title = "Reschedule order", section = "Orders", submitLabel = "Reschedule") {
        text("order", "Order ID", placeholder = "ord-1042", required = true)
        dateTime("when", "New time", required = true)
        choice("reason", "Reason", listOf("Customer asked", "Out of stock", "Courier delay"))
        toggle("notify", "Notify the customer", default = true)
        onSubmit { values ->
            FormResult.success("Moved ${values["order"]}", body = JSONObject(values).toString())
        }
    }
    Bugeye.registerCallAction(
        id = "reschedule-from-call",
        title = "Reschedule this order",
        form = "reschedule",
        matches = { call -> Uri.parse(call.url).path == "/get" },
    ) { call ->
        mapOf("order" to (Uri.parse(call.url).getQueryParameter("order") ?: "ord-1042"))
    }

    Bugeye.registerSessionData(id = "cart", title = "Cart") {
        """{"items":[{"sku":"tea-sampler","qty":2,"price":1299}],"coupon":"WINTER24","total":2598}"""
    }

    registerDebugScreens()
}
