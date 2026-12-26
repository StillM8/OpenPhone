package com.stillm8.openphone

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** One client for everything, so open connections are shared. */
object Net {
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder().fastFallback(true).followRedirects(false).followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).writeTimeout(30, TimeUnit.SECONDS)
            // Notices a connection that died in the background within seconds, instead of waiting for an answer that never comes.
            .pingInterval(5, TimeUnit.SECONDS).build()
    }
}
