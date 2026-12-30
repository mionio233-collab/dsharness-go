package io.github.hakunm.deepseekharness.local

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/**
 * Shared SSRF, safe-redirect, bounded-body, and symlink containment helpers
 * (aligned with iOS v1.3.2 P0-5 & P0-8 security hardening).
 */
internal object NetworkSafety {

    /**
     * Blocks loopback, unspecified, and link-local / cloud metadata hosts while allowing
     * public hosts and RFC1918 LAN addresses (192.168.x.x / 10.x.x.x / 172.16-31.x.x).
     */
    fun isBlockedSsrfHost(rawHost: String): Boolean {
        val host = rawHost.trim().trim('[', ']').trimEnd('.').lowercase(Locale.ROOT)
        if (host.isEmpty()) return true
        if (host == "localhost" || host.endsWith(".localhost") || host == "metadata.google.internal") return true
        if (host == "::1" || host == "::" || host == "0:0:0:0:0:0:0:1" || host == "0:0:0:0:0:0:0:0") return true
        if (host.startsWith("fe80:") || host.startsWith("fe9") && ':' in host ||
            host.startsWith("fea") && ':' in host || host.startsWith("feb") && ':' in host
        ) return true
        if (host.startsWith("::ffff:")) {
            val mapped = host.removePrefix("::ffff:")
            if (isBlockedIpv4Literal(mapped)) return true
        }
        if (isBlockedIpv4Literal(host)) return true

        // Check numeric IP parsing (handles decimal/octal/IPv6 forms when literal)
        val looksLikeIp = host.all { it in '0'..'9' || it == '.' || it == ':' || it in 'a'..'f' } &&
            ('.' in host || ':' in host)
        if (looksLikeIp) {
            val addr = runCatching { InetAddress.getByName(host) }.getOrNull()
            if (addr != null && isBlockedAddress(addr)) return true
        }
        return false
    }

    private fun isBlockedIpv4Literal(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        return octets[0] == 127 || octets[0] == 0 || (octets[0] == 169 && octets[1] == 254)
    }

    private fun isBlockedAddress(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress) return true
        if (addr is Inet4Address) {
            val b = addr.address
            val o0 = b[0].toInt() and 0xFF
            val o1 = b[1].toInt() and 0xFF
            if (o0 == 127 || o0 == 0 || (o0 == 169 && o1 == 254)) return true
        } else if (addr is Inet6Address) {
            val b = addr.address
            val first = b[0].toInt() and 0xFF
            val second = b[1].toInt() and 0xFF
            if (first == 0xFE && (second and 0xC0) == 0x80) return true // fe80::/10
        }
        return false
    }

    fun validateSafeHttpUrl(rawUrl: String, requireHttps: Boolean = false): HttpUrl {
        val parsed = rawUrl.trim().toHttpUrlOrNull()
            ?: throw IllegalArgumentException("unsupported url: $rawUrl")
        val scheme = parsed.scheme.lowercase(Locale.ROOT)
        if (requireHttps) {
            require(scheme == "https") { "Only HTTPS URLs are supported: $rawUrl" }
        } else {
            require(scheme == "http" || scheme == "https") { "unsupported url: $rawUrl" }
        }
        require(!isBlockedSsrfHost(parsed.host)) {
            "blocked loopback or link-local host: ${parsed.host}"
        }
        return parsed
    }

    /**
     * Executes a request on a redirect-disabled [OkHttpClient], manually validating every
     * redirect hop against SSRF rules and stripping credentials across origins.
     */
    fun executeWithSafeRedirects(
        client: OkHttpClient,
        initialRequest: Request,
        requireHttps: Boolean = false,
        maxRedirects: Int = 5,
    ): Response {
        var currentReq = initialRequest
        validateSafeHttpUrl(currentReq.url.toString(), requireHttps = requireHttps)
        var hops = 0
        while (true) {
            val response = client.newCall(currentReq).execute()
            val code = response.code
            val location = response.header("Location")
            if (code !in setOf(301, 302, 303, 307, 308) || location.isNullOrBlank()) {
                return response
            }
            response.close()
            if (++hops > maxRedirects) throw IOException("Too many redirects")
            val nextUrl = currentReq.url.resolve(location)
                ?: throw IOException("Invalid redirect target")
            validateSafeHttpUrl(nextUrl.toString(), requireHttps = requireHttps)
            if (requireHttps && !nextUrl.isHttps) {
                throw IOException("HTTPS downgrade redirect blocked")
            }
            val sameOrigin = currentReq.url.scheme == nextUrl.scheme &&
                currentReq.url.host.equals(nextUrl.host, ignoreCase = true) &&
                currentReq.url.port == nextUrl.port
            val nextBuilder = currentReq.newBuilder().url(nextUrl)
            if (!sameOrigin) {
                nextBuilder.removeHeader("Authorization")
                nextBuilder.removeHeader("Cookie")
            }
            if (code == 303 && currentReq.method != "GET" && currentReq.method != "HEAD") {
                nextBuilder.method("GET", null)
            }
            currentReq = nextBuilder.build()
        }
    }

    /**
     * Streams up to [maxBytes] from [response] without ever buffering an unbounded body in heap RAM.
     * If [failOnExceed] is true, throws [IOException] when the payload exceeds [maxBytes].
     */
    fun readBoundedBytes(response: Response, maxBytes: Int, failOnExceed: Boolean = true): ByteArray {
        val body = response.body ?: return ByteArray(0)
        val declared = body.contentLength()
        if (failOnExceed && declared > maxBytes.toLong()) {
            throw IOException("Response exceeds ${maxBytes / 1024} KB limit")
        }
        val source = body.source()
        val buffer = Buffer()
        val limit = maxBytes.toLong()
        while (buffer.size <= limit) {
            val remaining = (limit + 1L) - buffer.size
            val read = source.read(buffer, remaining)
            if (read == -1L) break
            if (!failOnExceed && buffer.size >= limit) {
                return buffer.readByteArray(minOf(buffer.size, limit))
            }
        }
        if (buffer.size > limit) {
            if (failOnExceed) throw IOException("Response exceeds ${maxBytes / 1024} KB limit")
            return buffer.readByteArray(limit)
        }
        return buffer.readByteArray()
    }

    /**
     * Checks [candidate] and every ancestor up to [baseCanonical] for symbolic links
     * (including dangling leaf symlinks whose target does not yet exist) to prevent sandbox escape.
     */
    fun assertContainedWithoutSymlinkEscape(baseCanonical: File, candidate: File, rawPathLabel: String = candidate.path) {
        val basePath = baseCanonical.canonicalFile.toPath().normalize()
        val candidatePath = candidate.toPath().normalize()
        require(candidatePath == basePath || candidatePath.startsWith(basePath)) {
            "path escapes sandbox: $rawPathLabel"
        }
        // Inspect every existing path prefix from base down to candidate
        val rel = if (candidatePath == basePath) null else basePath.relativize(candidatePath)
        var cursor: Path = basePath
        if (rel != null) {
            for (part in rel) {
                cursor = cursor.resolve(part)
                if (Files.isSymbolicLink(cursor)) {
                    val linkTarget = Files.readSymbolicLink(cursor)
                    val resolved = (if (linkTarget.isAbsolute) linkTarget else cursor.parent.resolve(linkTarget)).normalize()
                    val resolvedCanonical = runCatching { resolved.toFile().canonicalFile.toPath().normalize() }
                        .getOrDefault(resolved)
                    require(resolvedCanonical == basePath || resolvedCanonical.startsWith(basePath)) {
                        "path escapes sandbox via symlink: $rawPathLabel"
                    }
                }
            }
        }
        val canonical = candidate.canonicalFile.toPath().normalize()
        require(canonical == basePath || canonical.startsWith(basePath)) {
            "path escapes sandbox: $rawPathLabel"
        }
    }
}
