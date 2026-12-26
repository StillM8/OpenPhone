package com.stillm8.openphone

import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.Inet4Address
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** One client for everything, so open connections are shared. */
object Net {
    /** Changes to a fresh one when that turned out to be quicker. */
    @Volatile var http: OkHttpClient = OkHttpClient.Builder().fastFallback(true).followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS)
        // Notices a connection that died in the background within seconds, instead of waiting for an answer that never comes.
        .pingInterval(5, TimeUnit.SECONDS).build()
        private set

    /** Shares no connection with [http]. With [old], it only uses IPv4, for networks where IPv6 comes and goes. */
    fun fresh(old: Boolean): OkHttpClient = http.newBuilder().connectionPool(ConnectionPool())
        .dns(if (old) Dns { host -> Dns.SYSTEM.lookup(host).let { all -> all.filterIsInstance<Inet4Address>().ifEmpty { all } } } else Dns.SYSTEM).build()

    fun keep(client: OkHttpClient) { http = client }
}

/** Asks again another way when an answer takes too long to start, and takes whichever starts first. */
object Race {
    class Won<T>(val at: Int, val value: T)

    /** Starts [ways] [waitMs] apart, or at once when the ones before it failed. [drop] gets answers that came too late. */
    fun <T> run(ways: List<() -> T>, waitMs: Long, drop: (T) -> Unit, onSlow: (Int) -> Unit = {}): Won<T> {
        val done = LinkedBlockingQueue<Pair<Int, Result<T>>>()
        val lock = Any()
        var over = false
        var failed = 0
        var error: Throwable? = null
        ways.forEachIndexed { i, way ->
            if (i > 0) onSlow(i)
            Thread {
                val r = runCatching(way)
                val late = synchronized(lock) { if (!over) done.put(i to r); over }
                if (late) r.onSuccess(drop)
            }.start()
            val until = System.nanoTime() + waitMs * 1_000_000
            while (failed <= i) {
                val last = i == ways.lastIndex
                val (at, r) = (if (last) done.take() else done.poll(until - System.nanoTime(), TimeUnit.NANOSECONDS)) ?: break
                if (r.isSuccess) {
                    synchronized(lock) { over = true }
                    // Two can finish at the same moment.
                    while (true) (done.poll() ?: break).second.onSuccess(drop)
                    return Won(at, r.getOrThrow())
                }
                failed++
                error = r.exceptionOrNull()
            }
        }
        throw error ?: IOException("No answer")
    }
}
