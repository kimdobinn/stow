package dev.stow.android.standalone

import dev.stow.android.i18n.tr
import dev.stow.android.account.Cookie
import org.json.JSONObject
import java.io.IOException

/**
 * The signed-in account's subscriptions, over plain HTTP (a port of the Mac's
 * `SubscriptionsFetcher`, which drives a hidden web view): /feed/channels with the account's
 * cookies for the first page, then InnerTube `browse` continuations the way YouTube's web client
 * asks for them (SAPISIDHASH headers).
 */
class SubscriptionsImport(private val web: WebClient) {
    /** Throws [SignedOutByYouTube] when YouTube sends the request to its sign-in page. */
    suspend fun fetch(cookies: List<Cookie>, nowMs: Long = System.currentTimeMillis()): List<ChannelInfo> {
        val cookieHeader = AccountRequests.cookieHeader(cookies)
        val response = web.get(FEED_URL, mapOf("Cookie" to cookieHeader))
        if ("accounts.google.com" in response.finalUrl) throw SignedOutByYouTube()
        if (response.isSlowDown) throw SlowDown(tr("YouTube answered %s", response.status))
        if (response.status != 200) throw IOException(tr("YouTube answered %s for your subscriptions", response.status))
        val initial = AccountRequests.initialData(response.body) ?: throw SignedOutByYouTube()
        val config = AccountRequests.config(response.body)
        var page = SubscriptionsParser.parse(initial)
        val channels = ArrayList(page.channels)
        val seen = channels.mapTo(HashSet()) { it.id }
        val used = HashSet<String>()
        var pages = 1
        while (true) {
            val token = page.continuation ?: break
            if (!used.add(token) || channels.size >= MAX_CHANNELS || pages >= MAX_PAGES) break
            page = try {
                continuation(token, config, cookies, cookieHeader, nowMs / 1000)
            } catch (e: Exception) {
                // The pages read so far are still useful (channels can also be added by URL).
                break
            }
            pages++
            channels += page.channels.filter { seen.add(it.id) }
        }
        return channels.take(MAX_CHANNELS)
    }

    private suspend fun continuation(token: String, config: JSONObject, cookies: List<Cookie>, cookieHeader: String, ts: Long): SubscriptionsParser.Page {
        val body = JSONObject().put("context", config.optJSONObject("INNERTUBE_CONTEXT") ?: JSONObject()).put("continuation", token)
        val headers = HashMap(AccountRequests.continuationHeaders(config, cookies, ts))
        headers["Cookie"] = cookieHeader
        val response = web.post(BROWSE_URL, body.toString(), headers)
        if (response.status !in 200..299) throw IOException("browse HTTP ${response.status}")
        return SubscriptionsParser.parse(response.body)
    }

    companion object {
        const val FEED_URL = "https://www.youtube.com/feed/channels"
        const val BROWSE_URL = "https://www.youtube.com/youtubei/v1/browse?prettyPrint=false"
        const val MAX_CHANNELS = 500
        const val MAX_PAGES = 50
    }
}
