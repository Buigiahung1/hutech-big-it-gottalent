package com.uth.smsguard.kim

import com.uth.smsguard.HybridSecurityEngine
import java.net.IDN
import java.net.URI
import java.net.URLDecoder
import java.util.Locale
import uth.antiscam.core.model.Risk

/** Parses locally. Neither the URL nor the host is retained in evidence or sent for lookup. */
internal object LinkInspector {
    private enum class Flag(val kind: String, val label: String, val reason: String) {
        HOST("link_host", "tên miền", "Địa chỉ có tên miền hợp lệ về cú pháp. Chưa xác minh chủ sở hữu hay nội dung trang."),
        HTTP("link_http", "HTTP", "HTTP không mã hóa kết nối. Không nhập dữ liệu riêng tư."),
        IP("link_ip", "địa chỉ IP", "Địa chỉ dùng số IP thay vì tên miền của tổ chức."),
        SHORT("link_shortener", "rút gọn", "Liên kết rút gọn che điểm đến cuối. Hãy xin địa chỉ đầy đủ."),
        USER("link_userinfo", "có @", "Phần trước @ trong địa chỉ không phải máy chủ đích."),
        LOOKALIKE("link_lookalike", "tên miền dễ nhầm", "Tên miền có mã quốc tế hoặc chứa tên miền khác ở phía trước. Hãy đối chiếu phần cuối."),
        SENSITIVE("link_sensitive", "đăng nhập hoặc mã riêng", "Đường dẫn có dấu hiệu liên quan đến đăng nhập hoặc tham số nhạy cảm."),
        FILE("link_file", "tệp cài đặt", "Đường dẫn trỏ tới tệp cài đặt. Không cài ứng dụng từ tin nhắn."),
        DISGUISE("link_disguise", "đích bị che", "Tên miền nằm trước @ hoặc tệp cài đặt có đuôi tài liệu giả."),
        INVALID("link_invalid", "sai định dạng", "Không đọc được địa chỉ đích. Hãy sao chép lại toàn bộ liên kết.")
    }

    private val brands = mapOf("vietcombank" to "vietcombank.com.vn",
        "techcombank" to "techcombank.com", "dichvucong" to "dichvucong.gov.vn",
        "bocongan" to "bocongan.gov.vn")
    private val candidate = Regex(
        """(?i)(?<![\p{L}\p{N}_.@-])(?:https?://|www\.|(?:[\p{L}\p{N}-]{1,63}\.){1,12}(?:[a-z]{2,24}|[0-9]{1,3})(?=[/?#:]|[.,;!)]?(?:\s|$)))[^\s<>]*"""
    )
    private val marker = Regex("""⟦Liên kết: ([^⟦⟧]{1,200})⟧""")
    private val address = Regex("""(?:\d{1,3}\.){3}\d{1,3}""")
    private val loginPath = Regex("""(?i)(?:^|/)(?:login|sign-in|signin|dang-nhap|verify|otp|password)(?:[./_-]|$)""")
    private val secretField = Regex("""(?i)(?:^|&)(?:otp|password|token|secret|session|pin|access_token)=""")
    private val installer = Regex("""(?i)\.(?:apk|xapk|apks|apkm|exe|msi|scr)$""")
    private val documentSuffix = Regex("""(?i)\.(?:pdf|docx?|xlsx?|pptx?|jpe?g|png|txt|zip)$""")
    private val displayedDomain = Regex("""(?i)(?:[\p{L}\p{N}-]{1,63}\.){1,12}[a-z]{2,24}""")
    private val dotVariants = Regex("""[\u3002\uFF0E\uFF61]""")
    private val redirectKeys = setOf("url","redirect","redirect_url","redirect_uri","next","to","target","return_url","continue")
    private val shorteners = setOf("bit.ly", "tinyurl.com", "t.co", "is.gd", "cutt.ly", "shorturl.at", "rebrand.ly")
    private val nestedDomain = Regex("""\.(?:(?:gov|com|edu|net|org)\.vn|vn(?=\.[^.]+\.)|(?:com|net|org)(?!\.[a-z]{2}$))\.""")
    private val hiddenFormatting = Regex("""[\u200B-\u200D\u2060\uFEFF]""")
    private val attachment = Regex("""(?i)\.(?:pdf|docx?|xlsx?|pptx?|jpe?g|png|webp|mp[34]|txt|zip|apk|exe)$""")

    private fun isAddress(raw: String) = "://" in raw || raw.startsWith("www.", true) ||
        '/' in raw || !attachment.containsMatchIn(raw.trimEnd('.', ',', ';', '!', ')'))

    private fun flags(raw: String, inspectRedirect:Boolean=true, corroborate:((String,String,Int,Boolean,Boolean)->Unit)?=null): Set<Flag> {
        val invalid = setOf(Flag.INVALID)
        val token = raw.trimEnd('.', ',', ';', '!', ')', '"', '\'', '»', '”')
        val uri = try {
            URI(if (token.startsWith("https://",true) || token.startsWith("http://",true)) token else "https://$token")
        } catch (_: java.net.URISyntaxException) { return invalid }
        val authority = uri.rawAuthority ?: return invalid
        val endpoint = authority.substringAfterLast('@')
        val ipv6 = endpoint.startsWith("[")
        val name = if (ipv6) endpoint.substringBefore(']') + "]" else endpoint.substringBefore(':')
        val suffix = endpoint.removePrefix(name)
        if (suffix.isNotEmpty() && (!suffix.startsWith(':') || suffix.drop(1).toIntOrNull() !in 1..65535)) return invalid
        val host = try {
            if (ipv6) name else IDN.toASCII(name, IDN.USE_STD3_ASCII_RULES).trimEnd('.').lowercase(Locale.ROOT)
        } catch (_: IllegalArgumentException) { return invalid }
        if (!ipv6 && (host.length > 253 || '.' !in host)) return invalid
        val ip = address.matches(host)
        if (ip && host.split('.').any { it.toInt() > 255 }) return invalid
        val found = linkedSetOf<Flag>()
        if (uri.scheme.equals("http", true)) found += Flag.HTTP
        if ('@' in authority) {
            found += Flag.USER
            if (displayedDomain.matches(uri.userInfo.orEmpty())) found += Flag.DISGUISE
        }
        if (ip || ipv6) found += Flag.IP
        if (host.removePrefix("www.") in shorteners) found += Flag.SHORT
        if (host.split('.').any { it.startsWith("xn--") } || nestedDomain.containsMatchIn(host)) found += Flag.LOOKALIKE
        // Normalize evidence only, not the destination or any displayed text.
        val path = uri.path.orEmpty().replace(hiddenFormatting, "")
        val filename = path.substringAfterLast('/').substringBefore(';').trimEnd('.', ' ')
        if (installer.containsMatchIn(filename)) {
            found += Flag.FILE
            if (documentSuffix.containsMatchIn(filename.substringBeforeLast('.'))) found += Flag.DISGUISE
        }
        val fragment = uri.fragment.orEmpty().replace(hiddenFormatting, "")
        if (secretField.containsMatchIn(uri.query.orEmpty().replace(hiddenFormatting, "")) ||
            secretField.containsMatchIn(fragment.substringAfter('?')) ||
            (found.isNotEmpty() && (loginPath.containsMatchIn(path) || loginPath.containsMatchIn(fragment.substringBefore('?'))))) {
            found += Flag.SENSITIVE
        }
        if (corroborate != null && !ipv6) {
            val skeleton = IDN.toUnicode(host).lowercase(Locale.ROOT)
                .replace('0','o').replace('1','i').replace('\u0430','a').replace('\u043e','o')
                .replace('\u0435','e').replace('\u0456','i').replace("-", "").replace(".", "")
            val imitation = brands.any { (brand, official) ->
                brand in skeleton && host != official && !host.endsWith("."+official)
            }
            if (imitation) found += Flag.LOOKALIKE
            val lexical = HybridSecurityEngine.lexicalScore(host,
                path + " " + uri.query.orEmpty() + " " + fragment,
                Flag.HTTP in found, ip, Flag.SHORT in found)
            val rawPathQuery=uri.rawPath.orEmpty()+(uri.rawQuery?.let { "?$it" } ?: "")
            corroborate(host,rawPathQuery,lexical,lexical >= 3 || imitation || Flag.FILE in found ||
                (Flag.LOOKALIKE in found && Flag.SENSITIVE in found),
                Flag.SENSITIVE in found && (Flag.HTTP in found || Flag.SHORT in found))
        }
        // Inspect only explicit HTTP(S) destinations. Never follow a link, turn an
        // arbitrary query into a URL, or combine weak flags from different hosts.
        val query = uri.rawQuery
        if (inspectRedirect && query != null) {
            var fallback: Set<Flag>? = null
            val destinations = query.splitToSequence('&')
                .filter { it.substringBefore('=').lowercase(Locale.ROOT) in redirectKeys }.take(8)
            for (parameter in destinations) {
                val target=try { URLDecoder.decode(parameter.substringAfter('=',""),"UTF-8") }
                    catch (_:IllegalArgumentException) { continue }
                if (!target.startsWith("https://",true) && !target.startsWith("http://",true)) continue
                val nested=flags(target.replace(hiddenFormatting,""),inspectRedirect=false,corroborate=corroborate)
                when (risk(nested)) {
                    Risk.HIGH -> return nested
                    Risk.CAUTION -> fallback = nested
                    else -> Unit
                }
            }
            if (found.isEmpty() && fallback != null) return fallback
        }
        return found.ifEmpty { setOf(Flag.HOST) }
    }

    private fun risk(flags: Set<Flag>): Risk = when {
        Flag.INVALID in flags -> Risk.INSUFFICIENT
        Flag.DISGUISE in flags -> Risk.HIGH
        Flag.HOST in flags -> Risk.NO_SIGNAL
        (Flag.USER in flags || Flag.IP in flags || Flag.LOOKALIKE in flags) &&
            (Flag.SENSITIVE in flags || Flag.FILE in flags) -> Risk.HIGH
        else -> Risk.CAUTION
    }

    /** For transient notifications: no trust in user-supplied evidence markers. */
    fun rawRisk(text: String, corroborate:((String,String,Int,Boolean,Boolean)->Unit)?=null): Risk? = candidate.findAll(text.replace(hiddenFormatting,"").replace(dotVariants,"."))
        .filter { isAddress(it.value) }.map { risk(flags(it.value,corroborate=corroborate)) }
        .maxByOrNull { priority(it) }

    private fun priority(risk: Risk) = when (risk) {
        Risk.HIGH -> 3
        Risk.CAUTION -> 2
        Risk.INSUFFICIENT -> 1
        Risk.NO_SIGNAL -> 0
    }
}
