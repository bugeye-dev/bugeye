package dev.bugeye.runtime.tools;

import dev.bugeye.tools.CallPrefill;
import dev.bugeye.tools.FormSubmit;

/** Java code may return null where Kotlin says it can't. */
final class JavaNulls {
    private JavaNulls() {
    }

    static CallPrefill prefill() {
        return call -> null;
    }

    static FormSubmit submit() {
        return values -> null;
    }
}
