package com.stillm8.openphone

import android.content.Context
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import okhttp3.Call
import okhttp3.Connection
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** One client for everything, so open connections are shared. */
object Net {
    /** Each ping wakes the radio, so a connection nobody uses is closed after a while. Opening OpenPhone again sets up a new one. */
    private fun pool() = ConnectionPool(5, 40, TimeUnit.SECONDS)

    /** Changes to a fresh one when that turned out to be quicker. */
    @Volatile var http: OkHttpClient = OkHttpClient.Builder().fastFallback(true).followRedirects(false).followSslRedirects(false)
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS)
        // Notices a connection that died in the background within seconds, instead of waiting for an answer that never comes.
        .pingInterval(5, TimeUnit.SECONDS).connectionPool(pool()).build()
        private set

    /** Shares no connection with [http]. With [old], it only uses IPv4, for networks where IPv6 comes and goes. */
    fun fresh(old: Boolean): OkHttpClient = http.newBuilder().connectionPool(pool())
        .dns(if (old) Dns { host -> Dns.SYSTEM.lookup(host).let { all -> all.filterIsInstance<Inet4Address>().ifEmpty { all } } } else Dns.SYSTEM).build()

    fun keep(client: OkHttpClient) { http = client }

    /**
     * Xiaomi's Wi-Fi traffic mode is on: whatever isn't in front loses the internet for 25 seconds out of 30, also Google's speech
     * service. Its name in the settings isn't documented, so on other versions this may stay quiet.
     */
    fun heldBack(context: Context) = runCatching { Settings.System.getInt(context.contentResolver, "user_network_priority_enabled", 0) > 0 }.getOrDefault(false)

    /** Power saving is on, from Android itself or Xiaomi's own. Either may hold back apps that aren't in front. */
    fun saving(context: Context) = context.getSystemService(PowerManager::class.java).isPowerSaveMode ||
        runCatching { Settings.System.getInt(context.contentResolver, "POWER_SAVE_MODE_OPEN", 0) > 0 }.getOrDefault(false)

    /** Whether the user lets OpenPhone run without battery limits. */
    fun unlimited(context: Context) = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
}

/** Writes down how long each part of opening and using a connection took. Never what was asked, or of whom. */
class Trace(private val name: Int) : EventListener() {
    private val start = System.nanoTime()
    private val parts = StringBuilder()
    @Synchronized private fun at(what: String) { if (parts.length < 600) parts.append(' ').append(what).append('=').append((System.nanoTime() - start) / 1_000_000) }
    private fun ip(a: InetSocketAddress) = if (a.address is Inet4Address) "4" else "6"

    override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) = at("dns(${inetAddressList.size})")
    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) = at("connect${ip(inetSocketAddress)}")
    override fun secureConnectStart(call: Call) = at("tls")
    override fun secureConnectEnd(call: Call, handshake: Handshake?) = at("secure")
    override fun connectFailed(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: Protocol?, ioe: IOException) = at("failed${ip(inetSocketAddress)}(${ioe.javaClass.simpleName})")
    override fun connectionAcquired(call: Call, connection: Connection) = at("use(${connection.protocol()})")
    override fun requestHeadersStart(call: Call) = at("send")
    override fun requestBodyEnd(call: Call, byteCount: Long) = at("sent")
    override fun requestFailed(call: Call, ioe: IOException) = at("sendFailed(${ioe.javaClass.simpleName})")
    override fun responseHeadersEnd(call: Call, response: Response) { at("answer"); done() }
    override fun responseFailed(call: Call, ioe: IOException) = at("noAnswer(${ioe.javaClass.simpleName} ${ioe.message?.take(40)})")
    override fun callFailed(call: Call, ioe: IOException) { at("gaveUp"); done() }
    private fun done() { Log.i("OpenPhone", "Connection $name:$parts") }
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
