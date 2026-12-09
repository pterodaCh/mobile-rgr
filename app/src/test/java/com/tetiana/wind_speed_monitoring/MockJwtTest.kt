package com.tetiana.wind_speed_monitoring

import com.tetiana.wind_speed_monitoring.auth.token.JwtClaims
import com.tetiana.wind_speed_monitoring.auth.token.JwtVerification
import com.tetiana.wind_speed_monitoring.auth.token.MockJwt
import com.tetiana.wind_speed_monitoring.domain.model.AuthSession
import com.tetiana.wind_speed_monitoring.domain.model.UserRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Перевіряємо формат токена, його підпис, термін дії та захист від підробки
class MockJwtTest {

    private val secret = "test-secret"
    private val now = 1_800_000_000L

    private fun claims(role: UserRole = UserRole.VIEWER, exp: Long = now + 900) = JwtClaims(
        subject = "viewer", email = "viewer@ves.ua", role = role.name,
        issuedAtSec = now, expiresAtSec = exp, tokenId = "id-1", issuer = MockJwt.ISSUER
    )

    @Test
    fun signedToken_hasThreeBase64UrlParts_andIsValid() {
        val token = MockJwt.sign(claims(), secret)
        val parts = token.split('.')
        assertEquals(3, parts.size)
        assertTrue(parts.none { it.contains('=') || it.contains('+') || it.contains('/') })
        val result = MockJwt.verify(token, secret, now)
        assertTrue(result is JwtVerification.Valid)
        assertEquals("VIEWER", (result as JwtVerification.Valid).claims.role)
    }

    @Test
    fun clientDecode_readsRoleAndExpiry() {
        val session = AuthSession.fromToken(MockJwt.sign(claims(UserRole.OPERATOR), secret))
        assertNotNull(session)
        assertEquals(UserRole.OPERATOR, session!!.role)
        assertEquals((now + 900) * 1000, session.expiresAtMs)
    }

    @Test
    fun tamperedRole_isRejectedByServerSignatureCheck() {
        val token = MockJwt.sign(claims(UserRole.VIEWER), secret)
        val forged = MockJwt.tamperRole(token, UserRole.ADMIN.name)!!
        // Клієнт бачить роль ADMIN, але сервер відхиляє такий підпис
        assertEquals("ADMIN", MockJwt.decode(forged)?.role)
        assertEquals(JwtVerification.BadSignature, MockJwt.verify(forged, secret, now))
    }

    @Test
    fun wrongSecret_isBadSignature() {
        val token = MockJwt.sign(claims(), secret)
        assertEquals(JwtVerification.BadSignature, MockJwt.verify(token, "other", now))
    }

    @Test
    fun expiredToken_isDetected() {
        val token = MockJwt.sign(claims(exp = now - 1), secret)
        assertTrue(MockJwt.verify(token, secret, now) is JwtVerification.Expired)
        assertTrue(AuthSession.fromToken(token)!!.isExpired(now * 1000))
    }

    @Test
    fun garbageAndAlgNone_areMalformed() {
        assertEquals(JwtVerification.Malformed, MockJwt.verify(null, secret, now))
        assertEquals(JwtVerification.Malformed, MockJwt.verify("abc.def", secret, now))
        // Заголовок з alg none це відома атака на JWT, такий токен не приймаємо
        val token = MockJwt.sign(claims(), secret)
        val noneHeader = "eyJhbGciOiJub25lIiwidHlwIjoiSldUIn0"
        val parts = token.split('.')
        assertEquals(JwtVerification.Malformed, MockJwt.verify("$noneHeader.${parts[1]}.${parts[2]}", secret, now))
    }
}
