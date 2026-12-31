package media.conduit.mobile.foundation

import kotlinx.serialization.Serializable

@Serializable
data class ServerEndpoint(
    val baseUrl: String,
    val label: String,
    val hosted: Boolean = false,
)

val LocalStandaloneEndpoint = ServerEndpoint(
    baseUrl = "local://standalone",
    label = "Cihaz İçi (Sunucusuz)",
    hosted = false,
)

val DefaultServerEndpoint = LocalStandaloneEndpoint

sealed interface EndpointValidation {
    data class Valid(val endpoint: ServerEndpoint) : EndpointValidation
    data class Invalid(val message: String) : EndpointValidation
}

object ServerEndpointValidator {
    fun validate(input: String): EndpointValidation {
        val trimmed = input.trim().trimEnd('/')
        if (trimmed.isEmpty()) return EndpointValidation.Invalid("Bir sunucu adresi girin")
        if (trimmed.any(Char::isWhitespace)) {
            return EndpointValidation.Invalid("Sunucu adresleri boşluk içeremez")
        }

        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd <= 0) {
            return EndpointValidation.Invalid("Sunucu adresine https:// ekleyin")
        }
        val scheme = trimmed.substring(0, schemeEnd).lowercase()
        if (scheme != "https" && scheme != "http") {
            return EndpointValidation.Invalid("Sunucu adresleri HTTP veya HTTPS kullanmalıdır")
        }
        val authority = trimmed.substring(schemeEnd + 3)
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
        if (authority.isBlank() || authority.contains('@')) {
            return EndpointValidation.Invalid("Kimlik bilgileri olmadan geçerli bir sunucu adresi girin")
        }
        val host = authority.substringBefore(':').lowercase()
        val localDevelopmentHost = host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2" || host.startsWith("192.168.") || host.startsWith("10.") || host.matches(Regex("172\\.(1[6-9]|2[0-9]|3[01])\\..*"))
        if (scheme != "https" && !localDevelopmentHost) {
            return EndpointValidation.Invalid("Yerel geliştirme sunucusuna bağlanmıyorsanız HTTPS kullanın")
        }

        return EndpointValidation.Valid(
            ServerEndpoint(
                baseUrl = trimmed,
                label = if (localDevelopmentHost) "Local development" else host,
            ),
        )
    }
}
