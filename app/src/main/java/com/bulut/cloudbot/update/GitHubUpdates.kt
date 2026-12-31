package com.bulut.cloudbot.update

import com.bulut.cloudbot.diagnostics.ErrorCode
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Only GitHub API is sent the optional local credential. Redirects never carry it. */
class GitHubUpdates(private val token: String?) {
    private val root = "https://api.github.com/repos/bulutaltun-tech/Cloudbot"
    private val shaPattern = Regex("[a-f0-9]{64}")
    private val tagPattern = Regex("v0\\.1\\.([1-9][0-9]{0,9})")
    private fun safeSha(value: String): String = value.also { require(shaPattern.matches(it)) }
    private fun open(url: URL,accept: String,redirects: Int = 0): HttpURLConnection {
        require(redirects <= 4 && url.protocol == "https" && url.port == -1 && url.userInfo == null)
        require(url.host == "api.github.com" || url.host == "release-assets.githubusercontent.com" ||
            url.host == "objects.githubusercontent.com" || url.host == "github-releases.githubusercontent.com")
        val connection = url.openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = false
        connection.connectTimeout = 15000
        connection.readTimeout = 30000
        connection.setRequestProperty("Accept",accept)
        connection.setRequestProperty("User-Agent","CloudBot-Updater")
        if (url.host == "api.github.com" && redirects == 0 && !token.isNullOrBlank())
            connection.setRequestProperty("Authorization","Bearer " + token)
        val status = try { connection.responseCode }
        catch (e: Exception) { connection.disconnect(); throw e }
        if (status in listOf(301,302,303,307,308)) {
            val location = connection.getHeaderField("Location")
            connection.disconnect()
            require(!location.isNullOrBlank())
            val next = URL(url,location)
            require(next.host != "api.github.com")
            return open(next,accept,redirects+1)
        }
        if (status != 200) {
            val rateLimited = status == 429 || (status == 403 &&
                (connection.getHeaderField("X-RateLimit-Remaining") == "0" ||
                    connection.getHeaderField("Retry-After") != null))
            connection.disconnect()
            throw UpdateRequestException(UpdateHttpFailure.classify(
                status, rateLimited, url.host == "api.github.com", !token.isNullOrBlank()))
        }
        return connection
    }
    private fun <T> response(url: URL,accept: String,block: (InputStream) -> T): T {
        val connection = try { open(url,accept) }
        catch (e: java.io.IOException) { throw UpdateRequestException(ErrorCode.UPDATE_NETWORK_FAILED).apply { initCause(e) } }
        try { return connection.inputStream.use(block) }
        finally { connection.disconnect() }
    }
    private fun readText(stream: InputStream,limit: Int): String {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = stream.read(buffer)
            if (count < 0) break
            require(count > 0 && out.size()+count <= limit)
            out.write(buffer,0,count)
        }
        return out.toString("UTF-8")
    }
    private fun assets(release: JSONObject): Map<String,ReleaseAsset> {
        val entries = release.getJSONArray("assets")
        val result = mutableMapOf<String,ReleaseAsset>()
        for (i in 0 until entries.length()) {
            val a = entries.getJSONObject(i)
            if (a.optString("state") != "uploaded") continue
            val name = a.getString("name")
            val digest = a.optString("digest","").removePrefix("sha256:").takeIf { shaPattern.matches(it) }
            val item = ReleaseAsset(a.getLong("id"),name,a.getLong("size"),digest)
            require(item.id > 0 && item.size > 0 && name !in result)
            result[name] = item
        }
        return result
    }
    private fun assetUrl(id: Long) = URL(root + "/releases/assets/" + id)
    fun check(currentBuild: Long,base: File?): UpdateOffer? {
        val releases = response(URL(root + "/releases?per_page=30"),"application/vnd.github+json") {
            JSONArray(readText(it,2*1024*1024))
        }
        val latest = (0 until releases.length()).map { releases.getJSONObject(it) }
            .filter { !it.optBoolean("draft") }
            .mapNotNull { item ->
                val build = tagPattern.matchEntire(item.optString("tag_name"))?.groupValues?.get(1)?.toLongOrNull()
                if (build == null || build > 2100000000L) null else build to item
            }.maxByOrNull { it.first } ?: return null
        if (latest.first <= currentBuild) return null
        val assets = assets(latest.second)
        val full = assets["CloudBot.apk"] ?: error("APK asset missing")
        require(full.size in 1L..DeltaFormat.MAX_APK_BYTES)
        val meta = assets["CloudBot-update.json"] ?: error("Update manifest missing")
        require(meta.size in 1L..(128L*1024))
        val raw = response(assetUrl(meta.id),"application/octet-stream") { readText(it,128*1024) }
        require(raw.toByteArray(Charsets.UTF_8).size.toLong() == meta.size)
        meta.digest?.let { require(DeltaFormat.hex(MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))) == it) }
        val manifest = JSONObject(raw)
        require(manifest.getInt("schema") == 1 && manifest.getLong("build") == latest.first &&
            manifest.getString("packageName") == CLOUD_PACKAGE && manifest.getString("signerSha256") == CLOUD_SIGNER)
        val apk = manifest.getJSONObject("apk")
        val apkSha = safeSha(apk.getString("sha256"))
        require(apk.getString("name") == full.name && apk.getLong("size") == full.size &&
            (full.digest == null || full.digest == apkSha))
        var choice: UpdateDelta? = null
        var reason: DeltaUnavailable? = if (base == null || !base.isFile || !base.canRead())
            DeltaUnavailable.NO_BASE else DeltaUnavailable.NO_PATCH
        val deltas = manifest.getJSONArray("deltas")
        for (i in 0 until deltas.length()) {
            val d = deltas.getJSONObject(i)
            if (d.getLong("fromBuild") != currentBuild || base == null || reason == DeltaUnavailable.NO_BASE) continue
            reason = DeltaUnavailable.ASSET_MISMATCH
            val baseSha = safeSha(d.getString("baseSha256"))
            val baseSize = d.getLong("baseSize")
            val asset = assets[d.getString("name")] ?: continue
            val sha = safeSha(d.getString("sha256"))
            if (asset.name != "CloudBot-" + currentBuild + "-" + latest.first + ".delta" ||
                asset.size != d.getLong("size") || asset.size >= full.size ||
                (asset.digest != null && asset.digest != sha)) continue
            reason = deltaBaseIssue(base.length(),baseSize,{ DeltaFormat.sha256(base) },baseSha)
            if (reason != null) continue
            choice = UpdateDelta(currentBuild,baseSha,baseSize,asset,sha)
            break
        }
        return UpdateOffer(latest.first,full,apkSha,choice,reason)
    }

    fun download(asset: ReleaseAsset,sha: String,target: File,progress: (Long,Long) -> Unit) {
        require(asset.size in 1L..DeltaFormat.MAX_APK_BYTES && safeSha(sha) == sha)
        try {
            response(assetUrl(asset.id),"application/octet-stream") { input ->
                val hash = MessageDigest.getInstance("SHA-256")
                target.outputStream().buffered().use { out ->
                    var count = 0L
                    val buffer = ByteArray(128*1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        require(n > 0 && count+n <= asset.size)
                        out.write(buffer,0,n)
                        hash.update(buffer,0,n)
                        count += n
                        progress(count,asset.size)
                    }
                    require(count == asset.size && DeltaFormat.hex(hash.digest()) == sha)
                }
            }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
    }
}


