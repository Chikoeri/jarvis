package com.jarvis.core.brain

import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** One shared OkHttp client for every direct provider call (HTTPS and WSS). */
object HttpClients {
    val shared: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
