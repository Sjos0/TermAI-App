package com.example.data

import java.io.IOException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import okio.Timeout

/** OkHttp-compatible cancellation handle for a stream carried by RelayTransport. */
internal class RelayCall(
    private val originalRequest: Request,
    private val cancelAction: () -> Unit,
) : Call {
    @Volatile private var canceled = false
    override fun request(): Request = originalRequest
    override fun execute(): Response = throw IOException("relay_stream_is_async")
    override fun enqueue(responseCallback: Callback) {
        responseCallback.onFailure(this, IOException("relay_stream_is_async"))
    }
    override fun cancel() { if (!canceled) { canceled = true; cancelAction() } }
    override fun isExecuted(): Boolean = true
    override fun isCanceled(): Boolean = canceled
    override fun timeout(): Timeout = Timeout.NONE
    override fun clone(): Call = RelayCall(originalRequest, cancelAction)
}
