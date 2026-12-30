package com.cl0de.app.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import java.net.Inet6Address

/**
 * The resolv.conf of the Ubuntu inside the app. It used to name only 1.1.1.1 and 8.8.8.8, and on networks that
 * close those (some carriers, school and office Wi-Fi, a VPN that lets out only its own DNS) every provider
 * failed with "getaddrinfo EAI_AGAIN". Now the phone's own DNS servers for the current network come first,
 * the public ones after them, and the file is rewritten whenever the network changes.
 */
object Dns {
    private const val FALLBACK = "1.1.1.1"
    private var callback: ConnectivityManager.NetworkCallback? = null
    /** The last network list [write] was given; [reassert] re-applies it on every guest spawn. */
    @Volatile private var last: List<String> = emptyList()

    fun servers(ctx: Context): List<String> {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
        val lp = runCatching { cm.getLinkProperties(cm.activeNetwork) }.getOrNull() ?: return emptyList()
        return own(lp)
    }

    // link-local IPv6 needs an interface name glibc can't take from this file
    private fun own(lp: LinkProperties) = lp.dnsServers.filterNot { it is Inet6Address && it.isLinkLocalAddress }.mapNotNull { it.hostAddress }

    fun write(paths: RuntimePaths, list: List<String>) {
        last = list
        // glibc reads at most three servers; with no network DNS this is exactly the three public ones
        val all = (list.take(2) + FALLBACK + "8.8.8.8" + "9.9.9.9").distinct().take(3)
        val text = all.joinToString("") { "nameserver $it\n" } + "options timeout:2 attempts:2\n"
        val f = paths.host("/etc/resolv.conf")
        if (f.parentFile?.exists() != true) return
        // idempotent, and a symlink is replaced, never written through: Ubuntu ships resolv.conf as a
        // link into /run, which from the host resolves on Android, not in the guest
        val link = runCatching { java.nio.file.Files.isSymbolicLink(f.toPath()) }.getOrDefault(false)
        if (!link && runCatching { f.readText() }.getOrNull() == text) return
        // atomic swap through a sibling file: a guest process already running never sees it missing.
        // Every failure is swallowed: fixing DNS must never block a spawn.
        runCatching {
            val tmp = java.io.File(f.parentFile, "resolv.conf.cl0de-new")
            tmp.delete()
            tmp.writeText(text)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }

    /**
     * Re-assert resolv.conf before every guest spawn (ProotCommand.build is the one funnel): a root
     * process in the guest that scrambled the file does not keep it scrambled until the network
     * changes. Idempotent, so the common case is one read and compare. Before the first [watch] the
     * remembered list is empty and the three public servers stand.
     */
    fun reassert(paths: RuntimePaths) = runCatching { write(paths, last) }.let { Unit }

    fun watch(ctx: Context, paths: RuntimePaths) {
        write(paths, servers(ctx))
        if (callback != null) return
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) { write(paths, own(lp)) }
            override fun onLost(network: Network) { write(paths, servers(ctx)) }
        }
        if (runCatching { cm.registerDefaultNetworkCallback(cb) }.isSuccess) callback = cb
    }

    /** Mobile data: carriers put many customers behind one address, so a cap counted by address is shared like a VPN's. */
    fun onMobile(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        return runCatching { cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true }.getOrDefault(false)
    }

    /** True while a VPN carries the traffic: free models are capped by address, and a VPN's address is shared. */
    fun onVpn(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        return runCatching { cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN) == true }.getOrDefault(false)
    }
}
