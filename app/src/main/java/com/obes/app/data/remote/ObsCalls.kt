package com.obes.app.data.remote

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.Request
import okhttp3.Response

internal suspend fun <T> Call.Factory.readResponse(request: Request, read: (Response) -> T): T =
    suspendCancellableCoroutine { pending ->
        val call = newCall(request)
        pending.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = pending.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                try {
                    pending.resume(response.use(read))
                } catch (failure: Exception) {
                    pending.resumeWithException(failure)
                }
            }
        })
    }

internal fun webFormsBody(fields: List<Pair<String, String>>, overrides: Map<String, String>): FormBody =
    FormBody.Builder().apply {
        fields.filter { it.first !in overrides }.forEach { (name, value) -> add(name, value) }
        overrides.forEach { (name, value) -> add(name, value) }
    }.build()
