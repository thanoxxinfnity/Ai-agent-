package com.aura.agent.agent

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import com.aura.agent.App
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A message sent with no network at all is kept, and goes out by itself the moment the phone is online again (even after the app
 * was closed: the waiting chats are remembered). Only for the phone's own agent; the sandbox and gateway modes already wait.
 */
object OfflineSend {
    private val listening = AtomicBoolean(false)

    /** true only when the phone has no network at all (a slow or captive network still counts as one) */
    fun noNetwork(ctx: Context): Boolean = runCatching {
        (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).activeNetwork == null
    }.getOrDefault(false)

    /** keeps [chatId]'s message until the network is back */
    fun hold(app: App, chatId: String) { app.extras.setOffline(chatId, true); listen(app) }

    /** watches for the network once per app start; the waiting chats are sent when it comes */
    fun listen(app: App) {
        if (!listening.compareAndSet(false, true)) return
        runCatching {
            val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) { flush(app) }
            })
        }.onFailure { listening.set(false) }
    }

    /** sends every waiting chat's message now */
    @Synchronized fun flush(app: App): Int {
        val ids = app.extras.offlineChats.value
        for (id in ids) {
            app.extras.setOffline(id, false)
            if (!app.runner.isActive(id)) app.runner.start(id)
        }
        if (ids.isNotEmpty()) runCatching { AgentService.start(app) }
        return ids.size
    }
}
