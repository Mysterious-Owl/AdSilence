package com.adsilence

import android.annotation.TargetApi
import android.content.Context
import android.net.http.HttpEngine
import android.net.http.HttpException
import android.net.http.UrlRequest
import android.net.http.UrlResponseInfo
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executor
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** [needsHttp2] providers refuse HTTP/1.1, which is all that older Android versions offer. */
enum class DnsProvider(val title: Int, val host: String?, val needsHttp2: Boolean = false) {
    NETWORK(R.string.dns_network, null),
    CLOUDFLARE(R.string.dns_cloudflare, "cloudflare-dns.com"),
    QUAD9(R.string.dns_quad9, "dns.quad9.net", needsHttp2 = true),
    GOOGLE(R.string.dns_google, "dns.google");

    fun client(context: Context): DohClient? = when {
        host == null -> null
        Build.VERSION.SDK_INT >= 34 -> EngineDohClient(context, host)
        else -> SimpleDohClient(host)
    }

    companion object {
        val available get() = entries.filter { Build.VERSION.SDK_INT >= 34 || !it.needsHttp2 }
    }
}

/** DNS over HTTPS (RFC 8484). Blocks until answered; throws [IOException] on any failure. */
interface DohClient {
    fun ask(query: ByteArray): ByteArray
    fun close()
}

private const val DNS_MESSAGE = "application/dns-message"
private const val TIMEOUT_MS = 4000
private const val MAX_BODY = 65_535

private fun address(host: String, query: ByteArray) =
    "https://$host/dns-query?dns=" + Base64.getUrlEncoder().withoutPadding().encodeToString(query)

private fun check(status: Int, type: String?) {
    if (status != 200) throw IOException("HTTP $status")
    if (type?.startsWith(DNS_MESSAGE) != true) throw IOException("Not a DNS reply: $type") // a login page
}

/** For Android 13 and older. One lookup at a time per connection, so connections are limited. */
class SimpleDohClient(private val host: String) : DohClient {
    private val connections = Semaphore(5) // as many as Java keeps open for reuse

    override fun ask(query: ByteArray): ByteArray {
        if (!connections.tryAcquire(TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)) throw IOException("Busy")
        try {
            val http = URL(address(host, query)).openConnection() as HttpURLConnection
            http.connectTimeout = TIMEOUT_MS
            http.readTimeout = TIMEOUT_MS
            http.instanceFollowRedirects = false
            http.useCaches = false
            http.setRequestProperty("Accept", DNS_MESSAGE)
            http.setRequestProperty("User-Agent", "dns") // the default reveals the phone model
            try {
                check(http.responseCode, http.contentType)
                val body = ByteArrayOutputStream()
                http.inputStream.use { input -> // reading to the end lets the connection be reused
                    val buffer = ByteArray(4096)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        body.write(buffer, 0, n)
                        if (body.size() > MAX_BODY) throw IOException("Reply too large")
                    }
                }
                return body.toByteArray()
            } catch (e: IOException) {
                http.disconnect() // do not reuse a connection that failed
                throw e
            }
        } finally {
            connections.release()
        }
    }

    override fun close() = Unit
}

/** Android 14 and newer: all lookups share one HTTP/2 or HTTP/3 connection. */
@TargetApi(34)
class EngineDohClient(context: Context, private val host: String) : DohClient {
    private val engine: HttpEngine by lazy {
        HttpEngine.Builder(context.applicationContext)
            .setEnableHttp2(true)
            .setEnableQuic(true)
            .setEnableHttpCache(HttpEngine.Builder.HTTP_CACHE_DISABLED, 0)
            .setUserAgent("dns") // the default reveals the phone model
            .build()
    }
    private val direct = Executor { it.run() } // the callbacks below never block

    override fun ask(query: ByteArray): ByteArray {
        val answer = CompletableFuture<ByteArray>()
        val request = engine.newUrlRequestBuilder(address(host, query), direct, Reader(answer))
            .setDirectExecutorAllowed(true)
            .addHeader("Accept", DNS_MESSAGE)
            .build()
        request.start()
        try {
            return answer.get(TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            throw IOException("Timeout", e)
        } catch (e: ExecutionException) {
            throw IOException(e.cause)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException(e)
        } finally {
            request.cancel() // has no effect once finished
        }
    }

    override fun close() {
        // Shutting down is refused while requests are finishing. They time out within seconds.
        Thread {
            for (attempt in 1..5) {
                try {
                    engine.shutdown()
                    break
                } catch (_: IllegalStateException) {
                    Thread.sleep(2000)
                }
            }
        }.start()
    }

    private class Reader(private val answer: CompletableFuture<ByteArray>) : UrlRequest.Callback {
        private val body = ByteArrayOutputStream()

        override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) {
            fail(IOException("Unexpected redirect"), request)
        }

        override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
            try {
                check(info.httpStatusCode, info.headers.asMap["content-type"]?.firstOrNull())
                request.read(ByteBuffer.allocateDirect(4096))
            } catch (e: IOException) {
                fail(e, request)
            }
        }

        override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, buffer: ByteBuffer) {
            buffer.flip()
            val chunk = ByteArray(buffer.remaining()).also(buffer::get)
            body.write(chunk, 0, chunk.size)
            if (body.size() > MAX_BODY) return fail(IOException("Reply too large"), request)
            buffer.clear()
            request.read(buffer)
        }

        override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
            answer.complete(body.toByteArray())
        }

        override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, error: HttpException) {
            answer.completeExceptionally(error)
        }

        override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
            answer.completeExceptionally(IOException("Cancelled"))
        }

        private fun fail(e: IOException, request: UrlRequest) {
            answer.completeExceptionally(e)
            request.cancel()
        }
    }
}
