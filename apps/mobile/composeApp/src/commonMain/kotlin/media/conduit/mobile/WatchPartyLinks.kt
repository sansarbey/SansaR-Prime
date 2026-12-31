package media.conduit.mobile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.ktor.http.Url

/** Keeps an invitation through sign-in until a profile can display the join sheet. */
object WatchPartyLinks {
    var pending by mutableStateOf<String?>(null)
        internal set

    fun capture(url: String): Boolean {
        val parsed = runCatching { Url(url) }.getOrNull() ?: return false
        if (parsed.protocol.name != "conduit" || parsed.host != "party") return false
        pending = url
        return true
    }
}

internal fun watchPartyInviteToken(input: String, baseUrl: String): String {
    val value = input.trim()
    if (!value.contains("://")) {
        require(value.matches(Regex("[A-Za-z0-9_-]{32,100}"))) { "Geçerli bir davet kodu girin" }
        return value
    }
    val link = Url(value)
    val server = Url(baseUrl)
    if (link.protocol.name == "conduit" && link.host == "party") {
        require(link.parameters["server"]?.trimEnd('/') == baseUrl.trimEnd('/')) { "Önce davetin sunucusuna bağlanın" }
    } else {
        require(link.protocol.name in listOf("http", "https") && link.host == server.host) { "Bu davet başka bir sunucuya ait" }
        require(link.encodedPath.startsWith("/party/")) { "Geçerli bir davet kodu girin" }
    }
    val token = link.encodedPath.substringAfterLast('/')
    require(token.matches(Regex("[A-Za-z0-9_-]{32,100}"))) { "Geçerli bir davet kodu girin" }
    return token
}
