package dev.bugeye.tools

import dev.bugeye.BugeyeInternalApi

/**
 * A recorded call, as call actions see it. Header names compare ignoring case, and repeated headers are
 * joined by `, `. A body is null when absent or binary. Nothing is masked: it's the app's own data.
 */
public class CallInfo @BugeyeInternalApi constructor(
    public val method: String,
    public val url: String,
    /** Null when there was no response. */
    public val status: Int?,
    public val requestHeaders: Map<String, String>,
    public val responseHeaders: Map<String, String>,
    public val requestBody: String?,
    public val responseBody: String?,
    /** True when a body was cut at the capture limit or not kept. */
    public val bodyTruncated: Boolean,
) {
    override fun toString(): String = "CallInfo($method $url, status=$status)"
}
