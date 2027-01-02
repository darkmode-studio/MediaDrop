package com.darkmodestudio.mediadrop

import android.net.Uri
import android.util.Base64
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class InstagramMediaItem(
    val url: String,
    val isVideo: Boolean,
    val thumbUrl: String,
    val previewOnly: Boolean = false,
    val width: Int = 0,
    val height: Int = 0
)

internal fun InstagramMediaItem.matchesRequest(wantVideo: Boolean?, reelLink: Boolean): Boolean =
    !previewOnly && (!reelLink || isVideo) && (wantVideo == null || wantVideo == isVideo)

data class InstagramPostResult(
    val shortcode: String,
    val title: String,
    val uploader: String,
    val thumbnail: String,
    val items: List<InstagramMediaItem>
)

/**
 * Multi-strategy Instagram photo, carousel, reel, and story/highlight extractor modeled after
 * imputnet/cobalt's Instagram service (HTML embed -> Web GraphQL -> Mobile oEmbed/Info -> Authenticated Stories/Highlights).
 */
object InstagramExtractor {
    private const val CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    private const val MOBILE_UA =
        "Instagram 275.0.0.27.98 Android (33/13; 280dpi; 720x1423; Xiaomi; Redmi 7; onclite; qcom; en_US; 458229237)"

    @Volatile
    private var sessionCookie: String? = null

    fun setSessionCookie(cookie: String?) {
        sessionCookie = cookie?.takeIf { it.isNotBlank() }
    }

    private fun extractCookieValue(cookie: String?, key: String): String? {
        if (cookie.isNullOrBlank()) return null
        return cookie.split(";")
            .map { it.trim() }
            .firstOrNull { it.startsWith("$key=") }
            ?.substringAfter("=")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val noRedirectClient = client.newBuilder()
        .followRedirects(false)
        .build()

    fun isInstagramUrl(url: String): Boolean {
        val parsed = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return false
        val host = parsed.host?.lowercase(java.util.Locale.ROOT) ?: return false
        return parsed.scheme in listOf("http", "https") &&
            (host == "instagram.com" || host.endsWith(".instagram.com") ||
                host == "instagr.am" || host.endsWith(".instagr.am"))
    }

    fun isAudioPageUrl(url: String): Boolean {
        if (!isInstagramUrl(url)) return false
        val path = runCatching { java.net.URI(url.trim()).path }.getOrNull().orEmpty()
        return Regex("^/reels?/audio/[0-9]+/?$").matches(path)
    }

    fun isStoryOrHighlightUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("instagram.com/s/") || lower.contains("instagram.com/stories/")
    }

    fun extractShortcode(rawUrl: String): String? {
        if (isAudioPageUrl(rawUrl)) return null
        var resolved = rawUrl.trim()
        val shareMatch = Regex("""(?:instagram\.com|instagr\.am)/share/([A-Za-z0-9_-]+)""").find(resolved)
        if (shareMatch != null) {
            val shareId = shareMatch.groupValues[1]
            resolved = resolveShareRedirect("https://www.instagram.com/share/$shareId/") ?: resolved
        }
        val match = Regex("""(?:instagram\.com|instagr\.am)/(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)""").find(resolved)
        return match?.groupValues?.getOrNull(1)
    }

    private fun resolveShareRedirect(shareUrl: String): String? = runCatching {
        val req = Request.Builder()
            .url(shareUrl)
            .header("User-Agent", "curl/7.88.1")
            .build()
        noRedirectClient.newCall(req).execute().use { resp ->
            resp.header("Location")
        }
    }.getOrNull()

    fun fetchPost(rawUrl: String, wantVideo: Boolean? = null): InstagramPostResult? {
        if (isStoryOrHighlightUrl(rawUrl)) {
            return fetchStoryOrHighlight(rawUrl)
        }
        val shortcode = extractShortcode(rawUrl) ?: return null
        val reelLink = runCatching { java.net.URI(rawUrl).path }.getOrNull()
            ?.let { it.startsWith("/reel/") || it.startsWith("/reels/") || it.startsWith("/tv/") } == true
        fun usable(post: InstagramPostResult): Boolean =
            post.items.any { it.matchesRequest(wantVideo, reelLink) }
        // A cover is useful for display only. Never terminate a media lookup with it.
        var preview: InstagramPostResult? = null
        for (strategy in listOf<(String) -> InstagramPostResult?>(::fetchFromEmbed, ::fetchFromGraphQl, ::fetchFromMobileApi)) {
            val post = strategy(shortcode) ?: continue
            if (usable(post)) return post.copy(items = post.items.filter { it.matchesRequest(null, reelLink) })
            if (preview == null) preview = post
        }
        return if (wantVideo == null) preview?.let { p -> p.copy(items = p.items.map { it.copy(previewOnly = true) }) } else null
    }

    private fun fetchStoryOrHighlight(rawUrl: String): InstagramPostResult {
        val cookie = sessionCookie
        if (cookie.isNullOrBlank()) {
            throw IllegalStateException("Instagram login required for Stories & Highlights. Go to Settings → Instagram Account to sign in.")
        }
        val csrf = extractCookieValue(cookie, "csrftoken") ?: ""
        val uri = runCatching { Uri.parse(rawUrl.trim()) }.getOrNull()
        val rawStoryMediaId = uri?.getQueryParameter("story_media_id")
        val targetMediaId = rawStoryMediaId?.substringBefore("_")?.takeIf { it.isNotBlank() }
            ?: Regex("""instagram\.com/stories/[^/]+/([0-9]+)""").find(rawUrl)?.groupValues?.getOrNull(1)

        // Strategy A: Direct media info when story_media_id is present
        if (!targetMediaId.isNullOrBlank()) {
            val direct = fetchMobileMediaById(targetMediaId, cookie, csrf)
            if (direct != null && direct.items.isNotEmpty()) {
                return direct
            }
        }

        // Strategy B: Highlight reel_ids=highlight:<id>
        val highlightId = decodeHighlightId(rawUrl)
        if (!highlightId.isNullOrBlank()) {
            val reelId = "highlight:$highlightId"
            val encodedReel = URLEncoder.encode(reelId, "UTF-8")
            val req = Request.Builder()
                .url("https://i.instagram.com/api/v1/feed/reels_media/?reel_ids=$encodedReel")
                .header("User-Agent", MOBILE_UA)
                .header("X-IG-App-ID", "936619743392459")
                .header("X-ASBD-ID", "129477")
                .header("X-CSRFToken", csrf)
                .header("Cookie", cookie)
                .build()

            client.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    throw IllegalStateException("Instagram session expired. Please sign in again in Settings → Instagram Account.")
                }
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful || body.isBlank()) {
                    throw IllegalStateException("Failed to fetch Instagram highlight (HTTP ${resp.code}).")
                }
                val json = JSONObject(body)
                if (json.optString("message") == "login_required" || json.optBoolean("require_login", false)) {
                    throw IllegalStateException("Instagram session expired. Please sign in again in Settings → Instagram Account.")
                }
                val reelObj = json.optJSONObject("reels")?.optJSONObject(reelId)
                    ?: json.optJSONArray("reels_media")?.optJSONObject(0)
                    ?: throw IllegalStateException("Highlight not found or inaccessible.")
                val userObj = reelObj.optJSONObject("user")
                val owner = userObj?.optString("username")?.takeIf { it.isNotBlank() } ?: "Instagram"
                val title = reelObj.optString("title").takeIf { it.isNotBlank() } ?: "Highlight_$highlightId"
                val rawItems = reelObj.optJSONArray("items") ?: JSONArray()

                val parsedItems = mutableListOf<InstagramMediaItem>()
                for (i in 0 until rawItems.length()) {
                    val item = rawItems.optJSONObject(i) ?: continue
                    val pk = item.optString("pk").ifBlank { item.optString("id").substringBefore("_") }
                    if (!targetMediaId.isNullOrBlank() && pk != targetMediaId) continue
                    extractSingleMobileMedia(item)?.let { parsedItems.add(it) }
                }
                if (parsedItems.isEmpty() && !targetMediaId.isNullOrBlank()) {
                    throw IllegalStateException("The requested highlight item was not found or is no longer available.")
                }
                if (parsedItems.isEmpty()) {
                    throw IllegalStateException("No downloadable media found in this highlight.")
                }
                return InstagramPostResult(
                    shortcode = targetMediaId ?: highlightId,
                    title = title,
                    uploader = "@$owner",
                    thumbnail = parsedItems.first().thumbUrl,
                    items = parsedItems
                )
            }
        }

        // Strategy C: Active story by username (/stories/<username>/)
        val username = Regex("""instagram\.com/stories/([A-Za-z0-9._]+)""").find(rawUrl)?.groupValues?.getOrNull(1)
        if (!username.isNullOrBlank() && username != "highlights") {
            val userReq = Request.Builder()
                .url("https://i.instagram.com/api/v1/users/web_profile_info/?username=${URLEncoder.encode(username, "UTF-8")}")
                .header("User-Agent", MOBILE_UA)
                .header("X-IG-App-ID", "936619743392459")
                .header("X-ASBD-ID", "129477")
                .header("X-CSRFToken", csrf)
                .header("Cookie", cookie)
                .build()
            val userId = client.newCall(userReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val j = JSONObject(resp.body?.string().orEmpty())
                j.optJSONObject("data")?.optJSONObject("user")?.optString("id")?.takeIf { it.isNotBlank() }
            } ?: throw IllegalStateException("Could not resolve Instagram user @$username.")

            val reelReq = Request.Builder()
                .url("https://i.instagram.com/api/v1/feed/reels_media/?reel_ids=$userId")
                .header("User-Agent", MOBILE_UA)
                .header("X-IG-App-ID", "936619743392459")
                .header("X-CSRFToken", csrf)
                .header("Cookie", cookie)
                .build()
            client.newCall(reelReq).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    throw IllegalStateException("Instagram session expired. Please sign in again in Settings → Instagram Account.")
                }
                val json = JSONObject(resp.body?.string().orEmpty())
                val reelObj = json.optJSONObject("reels")?.optJSONObject(userId)
                    ?: json.optJSONArray("reels_media")?.optJSONObject(0)
                    ?: throw IllegalStateException("No active stories found for @$username.")
                val rawItems = reelObj.optJSONArray("items") ?: JSONArray()
                val parsedItems = mutableListOf<InstagramMediaItem>()
                for (i in 0 until rawItems.length()) {
                    val item = rawItems.optJSONObject(i) ?: continue
                    val pk = item.optString("pk").ifBlank { item.optString("id").substringBefore("_") }
                    if (!targetMediaId.isNullOrBlank() && pk != targetMediaId) continue
                    extractSingleMobileMedia(item)?.let { parsedItems.add(it) }
                }
                if (parsedItems.isEmpty()) {
                    throw IllegalStateException("Story expired or unavailable for @$username.")
                }
                return InstagramPostResult(
                    shortcode = targetMediaId ?: userId,
                    title = "${username}_story",
                    uploader = "@$username",
                    thumbnail = parsedItems.first().thumbUrl,
                    items = parsedItems
                )
            }
        }

        throw IllegalStateException("Unsupported Instagram story or highlight URL.")
    }

    private fun decodeHighlightId(rawUrl: String): String? {
        val direct = Regex("""instagram\.com/stories/highlights/([0-9]+)""").find(rawUrl)?.groupValues?.getOrNull(1)
        if (!direct.isNullOrBlank()) return direct

        val b64 = Regex("""instagram\.com/s/([A-Za-z0-9_=-]+)""").find(rawUrl)?.groupValues?.getOrNull(1) ?: return null
        return runCatching {
            val normalized = b64.replace('-', '+').replace('_', '/')
            val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
            val decoded = String(Base64.decode(padded, Base64.DEFAULT), Charsets.UTF_8)
            if (decoded.startsWith("highlight:")) decoded.removePrefix("highlight:").trim() else null
        }.getOrNull()
    }

    private fun fetchMobileMediaById(mediaId: String, cookie: String, csrf: String): InstagramPostResult? = runCatching {
        val req = Request.Builder()
            .url("https://i.instagram.com/api/v1/media/$mediaId/info/")
            .header("User-Agent", MOBILE_UA)
            .header("X-IG-App-ID", "936619743392459")
            .header("X-ASBD-ID", "129477")
            .header("X-CSRFToken", csrf)
            .header("Cookie", cookie)
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            val body = resp.body?.string().orEmpty()
            val item = JSONObject(body).optJSONArray("items")?.optJSONObject(0) ?: return@runCatching null
            parseMobileItem(mediaId, item)
        }
    }.getOrNull()

    fun downloadToFile(mediaUrl: String, target: File) {
        val req = Request.Builder()
            .url(mediaUrl)
            .header("User-Agent", CHROME_UA)
            .header("Referer", "https://www.instagram.com/")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code} downloading Instagram media")
            }
            val body = resp.body ?: throw IllegalStateException("Empty response body")
            target.outputStream().use { out ->
                body.byteStream().use { input -> input.copyTo(out) }
            }
        }
    }

    private fun fetchFromEmbed(shortcode: String): InstagramPostResult? = runCatching {
        val req = Request.Builder()
            .url("https://www.instagram.com/p/$shortcode/embed/captioned/")
            .header("User-Agent", CHROME_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Sec-Fetch-Dest", "document")
            .header("Sec-Fetch-Mode", "navigate")
            .build()
        val html = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            resp.body?.string().orEmpty()
        }
        if (html.isBlank()) return@runCatching null

        val initMatch = Regex(""""init",\[\],\[(.*?)\]\],""").find(html)
        if (initMatch != null) {
            val wrapperJson = runCatching { JSONObject(initMatch.groupValues[1]) }.getOrNull()
            val contextStr = wrapperJson?.optString("contextJSON").orEmpty()
            if (contextStr.isNotBlank()) {
                val contextJson = runCatching { JSONObject(contextStr) }.getOrNull()
                val gqlData = contextJson?.optJSONObject("gql_data")
                val media = gqlData?.optJSONObject("shortcode_media")
                    ?: gqlData?.optJSONObject("xdt_shortcode_media")
                if (media != null) {
                    parseGraphQlMedia(shortcode, media)?.let { return@runCatching it }
                }
            }
        }

        // Fallback: EmbeddedMediaImage or og:image in embed HTML
        val imgMatches = Regex("""class="EmbeddedMediaImage"[^>]*src="([^"]+)"""").findAll(html).toList()
        val decodedUrls = imgMatches.map { it.groupValues[1].replace("&amp;", "&") }.distinct()
        if (decodedUrls.isNotEmpty()) {
            return@runCatching InstagramPostResult(
                shortcode = shortcode,
                title = "Instagram_$shortcode",
                uploader = "Instagram",
                thumbnail = decodedUrls.first(),
                items = decodedUrls.map { InstagramMediaItem(url = it, isVideo = false, thumbUrl = it, previewOnly = true) }
            )
        }
        null
    }.getOrNull()

    private fun fetchFromGraphQl(shortcode: String): InstagramPostResult? = runCatching {
        val pageReq = Request.Builder()
            .url("https://www.instagram.com/p/$shortcode/")
            .header("User-Agent", CHROME_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .build()
        val html = client.newCall(pageReq).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            resp.body?.string().orEmpty()
        }
        if (html.isBlank()) return@runCatching null

        val lsd = extractEntryField(html, "LSD", "token") ?: "AVqbxe3J_YA"
        val csrf = extractEntryField(html, "InstagramSecurityConfig", "csrf_token") ?: ""
        val appId = extractEntryField(html, "DGWWebConfig", "appId") ?: "936619743392459"
        val bloks = extractEntryField(html, "WebBloksVersioningID", "versioningID") ?: ""
        val rev = extractEntryField(html, "InstagramWebPushInfo", "rollout_hash") ?: "1019933358"
        val igDid = extractEntryField(html, "PolarisSiteData", "device_id")
        val mid = extractEntryField(html, "PolarisSiteData", "machine_id")
        val cookie = buildList {
            if (csrf.isNotBlank()) add("csrftoken=$csrf")
            if (!igDid.isNullOrBlank()) add("ig_did=$igDid")
            if (!mid.isNullOrBlank()) add("mid=$mid")
            add("ig_nrcb=1")
        }.joinToString("; ")

        val variables = JSONObject()
            .put("shortcode", shortcode)
            .put("fetch_tagged_user_count", JSONObject.NULL)
            .put("hoisted_comment_id", JSONObject.NULL)
            .put("hoisted_reply_id", JSONObject.NULL)
            .toString()

        val form = FormBody.Builder()
            .add("__d", "www")
            .add("__a", "1")
            .add("__req", "b")
            .add("__rev", rev)
            .add("lsd", lsd)
            .add("fb_api_caller_class", "RelayModern")
            .add("fb_api_req_friendly_name", "PolarisPostActionLoadPostQueryQuery")
            .add("variables", variables)
            .add("server_timestamps", "true")
            .add("doc_id", "8845758582119845")
            .build()

        val gqlReqBuilder = Request.Builder()
            .url("https://www.instagram.com/graphql/query")
            .post(form)
            .header("User-Agent", CHROME_UA)
            .header("Accept", "*/*")
            .header("X-IG-App-ID", appId)
            .header("X-FB-LSD", lsd)
            .header("X-CSRFToken", csrf)
            .header("X-ASBD-ID", "129477")
            .header("X-FB-Friendly-Name", "PolarisPostActionLoadPostQueryQuery")
            .header("Cookie", cookie)
        if (bloks.isNotBlank()) gqlReqBuilder.header("X-Bloks-Version-Id", bloks)

        val bodyStr = client.newCall(gqlReqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            resp.body?.string().orEmpty()
        }
        val json = JSONObject(bodyStr)
        val data = json.optJSONObject("data") ?: return@runCatching null
        val media = data.optJSONObject("xdt_shortcode_media")
            ?: data.optJSONObject("shortcode_media")
            ?: return@runCatching null
        parseGraphQlMedia(shortcode, media)
    }.getOrNull()

    private fun fetchFromMobileApi(shortcode: String): InstagramPostResult? = runCatching {
        val encoded = URLEncoder.encode("https://www.instagram.com/p/$shortcode/", "UTF-8")
        val oembedReq = Request.Builder()
            .url("https://i.instagram.com/api/v1/oembed/?url=$encoded")
            .header("User-Agent", MOBILE_UA)
            .header("X-IG-App-Locale", "en_US")
            .build()
        val oembedBody = client.newCall(oembedReq).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            resp.body?.string().orEmpty()
        }
        val oembedJson = JSONObject(oembedBody)
        val mediaId = oembedJson.optString("media_id").ifBlank { return@runCatching null }

        val infoReqBuilder = Request.Builder()
            .url("https://i.instagram.com/api/v1/media/$mediaId/info/")
            .header("User-Agent", MOBILE_UA)
            .header("X-IG-App-Locale", "en_US")
        sessionCookie?.let { infoReqBuilder.header("Cookie", it) }

        val infoBody = client.newCall(infoReqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            resp.body?.string().orEmpty()
        }
        val item = JSONObject(infoBody).optJSONArray("items")?.optJSONObject(0) ?: return@runCatching null
        parseMobileItem(shortcode, item)
    }.getOrNull()

    private fun parseGraphQlMedia(shortcode: String, media: JSONObject): InstagramPostResult? {
        val owner = media.optJSONObject("owner")
        val uploader = owner?.optString("username")?.takeIf { it.isNotBlank() } ?: "Instagram"
        val captionEdges = media.optJSONObject("edge_media_to_caption")?.optJSONArray("edges")
        val rawCaption = captionEdges?.optJSONObject(0)?.optJSONObject("node")?.optString("text").orEmpty().trim()
        val title = rawCaption.lines().firstOrNull()?.take(80)?.ifBlank { null } ?: "Instagram_$shortcode"

        val items = mutableListOf<InstagramMediaItem>()
        val sidecar = media.optJSONObject("edge_sidecar_to_children")?.optJSONArray("edges")
        if (sidecar != null && sidecar.length() > 0) {
            for (i in 0 until sidecar.length()) {
                val node = sidecar.optJSONObject(i)?.optJSONObject("node") ?: continue
                val declaredVideo = node.optBoolean("is_video", false) || node.optString("__typename") in setOf("GraphVideo", "XDTGraphVideo")
                val isVideo = node.optString("video_url").isNotBlank()
                val displayUrl = bestDisplayUrl(node)
                val mediaUrl = if (isVideo) node.optString("video_url") else displayUrl
                if (mediaUrl.isNotBlank()) {
                    items.add(InstagramMediaItem(url = mediaUrl, isVideo = isVideo, thumbUrl = displayUrl.ifBlank { mediaUrl }, previewOnly = declaredVideo && !isVideo))
                }
            }
        } else {
            val declaredVideo = media.optBoolean("is_video", false) || media.optString("__typename") in setOf("GraphVideo", "XDTGraphVideo")
            val isVideo = media.optString("video_url").isNotBlank()
            val displayUrl = bestDisplayUrl(media)
            val mediaUrl = if (isVideo) media.optString("video_url") else displayUrl
            if (mediaUrl.isNotBlank()) {
                items.add(InstagramMediaItem(url = mediaUrl, isVideo = isVideo, thumbUrl = displayUrl.ifBlank { mediaUrl }, previewOnly = declaredVideo && !isVideo))
            }
        }
        if (items.isEmpty()) return null
        return InstagramPostResult(
            shortcode = shortcode,
            title = title,
            uploader = "@$uploader",
            thumbnail = items.first().thumbUrl,
            items = items
        )
    }

    private fun bestDisplayUrl(node: JSONObject): String {
        val resources = node.optJSONArray("display_resources")
        if (resources != null && resources.length() > 0) {
            var bestSrc = ""
            var bestWidth = -1
            for (i in 0 until resources.length()) {
                val r = resources.optJSONObject(i) ?: continue
                val w = r.optInt("config_width", 0)
                val src = r.optString("src")
                if (src.isNotBlank() && w >= bestWidth) {
                    bestWidth = w
                    bestSrc = src
                }
            }
            if (bestSrc.isNotBlank()) return bestSrc
        }
        return node.optString("display_url")
    }

    private fun parseMobileItem(shortcode: String, item: JSONObject): InstagramPostResult? {
        val user = item.optJSONObject("user")?.optString("username")?.takeIf { it.isNotBlank() } ?: "Instagram"
        val caption = item.optJSONObject("caption")?.optString("text")?.trim()?.lines()?.firstOrNull()?.take(80)
        val title = caption?.ifBlank { null } ?: "Instagram_$shortcode"

        val items = mutableListOf<InstagramMediaItem>()
        val carousel: JSONArray? = item.optJSONArray("carousel_media")
        if (carousel != null && carousel.length() > 0) {
            for (i in 0 until carousel.length()) {
                val c = carousel.optJSONObject(i) ?: continue
                extractSingleMobileMedia(c)?.let { items.add(it) }
            }
        } else {
            extractSingleMobileMedia(item)?.let { items.add(it) }
        }
        if (items.isEmpty()) return null
        return InstagramPostResult(
            shortcode = shortcode,
            title = title,
            uploader = "@$user",
            thumbnail = items.first().thumbUrl,
            items = items
        )
    }

    private fun extractSingleMobileMedia(obj: JSONObject): InstagramMediaItem? {
        val imgUrl = obj.optJSONObject("image_versions2")
            ?.optJSONArray("candidates")
            ?.let { arr ->
                var best = ""
                var maxPixels = -1
                for (i in 0 until arr.length()) {
                    val cand = arr.optJSONObject(i) ?: continue
                    val px = cand.optInt("width", 0) * cand.optInt("height", 0)
                    val u = cand.optString("url")
                    if (u.isNotBlank() && px >= maxPixels) {
                        maxPixels = px
                        best = u
                    }
                }
                best
            }.orEmpty()

        var vidWidth = 0
        var vidHeight = 0
        val vidUrl = obj.optJSONArray("video_versions")?.let { arr ->
            var best = ""
            var maxPixels = -1
            for (i in 0 until arr.length()) {
                val cand = arr.optJSONObject(i) ?: continue
                val px = cand.optInt("width", 0) * cand.optInt("height", 0)
                val u = cand.optString("url")
                if (u.isNotBlank() && px >= maxPixels) {
                    maxPixels = px
                    best = u
                    vidWidth = cand.optInt("width", 0)
                    vidHeight = cand.optInt("height", 0)
                }
            }
            best
        }.orEmpty()

        return when {
            vidUrl.isNotBlank() -> InstagramMediaItem(url = vidUrl, isVideo = true, thumbUrl = imgUrl.ifBlank { vidUrl }, width = vidWidth, height = vidHeight)
            imgUrl.isNotBlank() -> InstagramMediaItem(url = imgUrl, isVideo = false, thumbUrl = imgUrl, previewOnly = obj.optInt("media_type") == 2)
            else -> null
        }
    }

    private fun extractEntryField(html: String, entryName: String, field: String): String? {
        val pattern = Regex("""\["${Regex.escape(entryName)}",.*?,(\{.*?\}),\d+\]""")
        val rawObj = pattern.find(html)?.groupValues?.getOrNull(1) ?: return null
        return runCatching { JSONObject(rawObj).optString(field).takeIf { it.isNotBlank() } }.getOrNull()
    }
}
