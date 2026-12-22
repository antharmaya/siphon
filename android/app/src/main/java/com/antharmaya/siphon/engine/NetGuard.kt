package com.antharmaya.siphon.engine

import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** A link that isn't on the local network led to an address that is. Never retried: another try would follow the same link. */
class LocalNetworkRefused(message: String) : IOException(message)

/**
 * The link someone asked for, carried by every request made for it. [page] is what named the address
 * (the link itself, or the page it was found on); [url] is the address any sign-in belongs to.
 */
data class Asked(val page: String, val url: String = page)

/**
 * Checks each hop of a redirect before its request is sent, the phone's twin of the engine's
 * `netcheck.hop_guard`: a public link must not make the phone read a router page, a NAS or a service
 * on the phone itself and save the answer. It also keeps a sign-in on the site it belongs to, since
 * OkHttp sends a Cookie header on to whatever host a redirect names.
 *
 * It has to be a network interceptor: those run once per hop, an ordinary one once per call.
 */
class NetGuard(private val lookup: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val hop = chain.request()
        val first = chain.call().request()
        val asked = first.tag(Asked::class.java) ?: Asked(first.url.toString())
        refuseInward(hop.url.toString(), asked.page)
        val signedInHost = asked.url.toHttpUrlOrNull()?.host
        val request = if (hop.header("Cookie") != null && hop.url.host != signedInHost) {
            hop.newBuilder().removeHeader("Cookie").build()
        } else {
            hop
        }
        return chain.proceed(request)
    }

    /** 0 public, 1 a private network, 2 this phone or its link. A name counts as its most local address. */
    fun scopeOf(host: String): Int = runCatching { lookup(host).maxOf(::scope) }.getOrDefault(0)

    fun inward(url: String, page: String): Boolean {
        val to = url.toHttpUrlOrNull()?.host ?: return false
        val from = page.toHttpUrlOrNull()?.host ?: return false
        return to != from && scopeOf(to) > scopeOf(from)
    }

    fun refuseInward(url: String, page: String) {
        if (inward(url, page)) {
            throw LocalNetworkRefused("${url.toHttpUrlOrNull()?.host} is on a more local network than ${page.take(80)}")
        }
    }

    companion object {
        /** Same answers as the engine's `netcheck.scope` (tests/shared/link_rules.json). */
        fun scope(ip: InetAddress): Int {
            if (ip.isLoopbackAddress || ip.isLinkLocalAddress || ip.isAnyLocalAddress || ip.isMulticastAddress) return 2
            val b = ip.address.map { it.toInt() and 0xFF }
            val private = when (ip) {
                is Inet4Address -> ip.isSiteLocalAddress || b[0] == 0 || b[0] >= 240 ||
                    (b[0] == 100 && b[1] in 64..127) || // carrier-grade NAT, Tailscale
                    (b[0] == 198 && b[1] in 18..19) || (b[0] == 192 && b[1] == 0 && b[2] == 0)
                is Inet6Address -> b[0] in 0xFC..0xFD || ip.isSiteLocalAddress
                else -> false
            }
            return if (private) 1 else 0
        }
    }
}

/** This client with every hop of every redirect checked. */
fun OkHttpClient.guarded(guard: NetGuard = NetGuard()): OkHttpClient = newBuilder().addNetworkInterceptor(guard).build()

/** Siphon says who it is. Picture hosts that turn away a library's default name, or a program dressed as a browser, let it in. */
const val SIPHON_UA = "Siphon/${com.antharmaya.siphon.BuildConfig.VERSION_NAME} (Android; +https://github.com/antharmaya/siphon)"

/**
 * Requests that don't name themselves go out under Siphon's own name. A site that refuses it is
 * asked once more the way the phone's browser asks, since some only know browsers.
 */
fun OkHttpClient.Builder.named(): OkHttpClient.Builder = addInterceptor { c ->
    val asked = c.request()
    if (asked.header("User-Agent") != null) return@addInterceptor c.proceed(asked)
    val first = c.proceed(asked.newBuilder().header("User-Agent", SIPHON_UA).build())
    if (first.code != 403 || asked.method != "GET") return@addInterceptor first
    first.close()
    c.proceed(asked.newBuilder().header("User-Agent", EmbedFinder.UA).header("Accept", asked.header("Accept") ?: "*/*").header("Accept-Language", asked.header("Accept-Language") ?: "en").build())
}

fun Request.Builder.asked(asked: Asked): Request.Builder = tag(Asked::class.java, asked)
