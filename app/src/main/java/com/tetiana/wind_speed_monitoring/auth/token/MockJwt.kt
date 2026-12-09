package com.tetiana.wind_speed_monitoring.auth.token

import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import java.security.MessageDigest

// Тестовий JWT у справжньому форматі з трьох частин, заголовка, даних і підпису HMAC-SHA256
// Його можна вставити на jwt.io і подивитися вміст
// У даних токена лежать роль і термін дії, клієнт читає їх,
// щоб налаштувати інтерфейс і перевірити, чи токен ще дійсний
// Підпис може перевірити лише сервер, бо тільки він знає секрет
// Клієнт підпис не перевіряє, як і в справжніх застосунках
// Тому якщо змінити роль у токені, сервер відхилить його з кодом 401,
// адже підпис більше не збігається
// Приймаються лише токени з алгоритмом HS256, а токени з alg none відхиляються
// Код написаний на okio з OkHttp і Gson, тому його легко перевірити unit-тестами

data class JwtClaims(
    @SerializedName("sub") val subject: String? = null,  // логін
    @SerializedName("email") val email: String? = null,
    @SerializedName("name") val displayName: String? = null,
    @SerializedName("role") val role: String? = null,  // ADMIN, OPERATOR або VIEWER
    @SerializedName("iat") val issuedAtSec: Long? = null,  // коли видано
    @SerializedName("exp") val expiresAtSec: Long? = null,  // коли спливає
    @SerializedName("jti") val tokenId: String? = null,  // унікальний id токена
    @SerializedName("iss") val issuer: String? = null
)

private data class JwtHeader(
    @SerializedName("alg") val algorithm: String? = null,
    @SerializedName("typ") val type: String? = null
)

// Результат перевірки токена на сервері
sealed interface JwtVerification {
    data class Valid(val claims: JwtClaims) : JwtVerification
    data class Expired(val claims: JwtClaims) : JwtVerification
    data object Malformed : JwtVerification
    data object BadSignature : JwtVerification
}

object MockJwt {
    const val ISSUER = "ves-monitoring-mock-server"
    private const val ALGORITHM = "HS256"
    private val gson = Gson()

    fun sign(claims: JwtClaims, secret: String): String {
        val header = gson.toJson(JwtHeader(ALGORITHM, "JWT")).encodeUtf8().base64UrlNoPadding()
        val payload = gson.toJson(claims).encodeUtf8().base64UrlNoPadding()
        val signingInput = "$header.$payload"
        return "$signingInput.${signature(signingInput, secret).base64UrlNoPadding()}"
    }

    // Клієнт розбирає дані токена без перевірки підпису, щоб показати роль і термін дії
    fun decode(token: String?): JwtClaims? {
        val parts = token?.trim()?.split('.') ?: return null
        if (parts.size != 3) return null
        return runCatching {
            val json = parts[1].decodeBase64()?.utf8() ?: return null
            gson.fromJson(json, JwtClaims::class.java)
        }.getOrNull()
    }

    // Сервер перевіряє по черзі формат, алгоритм, підпис і термін дії
    fun verify(token: String?, secret: String, nowSec: Long): JwtVerification {
        val parts = token?.trim()?.split('.') ?: return JwtVerification.Malformed
        if (parts.size != 3 || parts.any { it.isEmpty() }) return JwtVerification.Malformed

        val header = runCatching {
            gson.fromJson(parts[0].decodeBase64()?.utf8(), JwtHeader::class.java)
        }.getOrNull()
        if (header?.algorithm != ALGORITHM) return JwtVerification.Malformed

        val expected = signature("${parts[0]}.${parts[1]}", secret).toByteArray()
        val actual = parts[2].decodeBase64()?.toByteArray() ?: return JwtVerification.Malformed
        // Порівнюємо за сталий час, щоб захиститися від timing-атак
        if (!MessageDigest.isEqual(expected, actual)) return JwtVerification.BadSignature

        val claims = decode(token) ?: return JwtVerification.Malformed
        val exp = claims.expiresAtSec ?: return JwtVerification.Malformed
        if (claims.subject.isNullOrBlank() || claims.role.isNullOrBlank()) return JwtVerification.Malformed
        return if (nowSec >= exp) JwtVerification.Expired(claims) else JwtVerification.Valid(claims)
    }

    // Демонстрація атаки, коли роль у токені підміняють на іншу
    // Підпис без секрету сервера перерахувати неможливо
    fun tamperRole(token: String, newRole: String): String? {
        val parts = token.split('.')
        if (parts.size != 3) return null
        val claims = decode(token) ?: return null
        val forgedPayload = gson.toJson(claims.copy(role = newRole)).encodeUtf8().base64UrlNoPadding()
        return "${parts[0]}.$forgedPayload.${parts[2]}"
    }

    private fun signature(input: String, secret: String): ByteString =
        input.encodeUtf8().hmacSha256(secret.encodeUtf8())

    // JWT використовує base64url без знаків рівності в кінці
    private fun ByteString.base64UrlNoPadding(): String = base64Url().trimEnd('=')
}
