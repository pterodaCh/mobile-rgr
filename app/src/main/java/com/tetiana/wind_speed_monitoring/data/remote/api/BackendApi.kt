package com.tetiana.wind_speed_monitoring.data.remote.api

import com.tetiana.wind_speed_monitoring.auth.token.AuthInterceptor
import com.tetiana.wind_speed_monitoring.data.remote.dto.AdminUsersDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.DiagnosticResponseDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.DispatchReportDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.LoginRequestDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.ProfileDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.RefreshRequestDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.RegisterRequestDto
import com.tetiana.wind_speed_monitoring.data.remote.dto.TokenResponseDto
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path

// REST API системи моніторингу на тестовому сервері
// Запити йдуть звичайним шляхом через Retrofit і OkHttp, а відповідає на них MockBackendInterceptor
// Щоб перейти на справжній сервер, достатньо прибрати цей Interceptor і змінити BASE_URL
// Заголовок Authorization тут не вказаний, його додає AuthInterceptor
// Відкриті запити позначені заголовком No-Authentication
interface BackendApi {

    @POST("api/v1/auth/login")
    suspend fun login(
        @Body body: LoginRequestDto,
        @Header(AuthInterceptor.NO_AUTH_HEADER) noAuth: String = "true"
    ): TokenResponseDto

    @POST("api/v1/auth/register")
    suspend fun register(
        @Body body: RegisterRequestDto,
        @Header(AuthInterceptor.NO_AUTH_HEADER) noAuth: String = "true"
    ): TokenResponseDto

    // Новий токен замість чинного
    @POST("api/v1/auth/refresh")
    suspend fun refresh(@Body body: RefreshRequestDto): TokenResponseDto

    // Захищені ресурси

    @GET("api/v1/secure/profile")
    suspend fun profile(): ProfileDto

    // Той самий ресурс, але навмисно без токена, щоб отримати 401
    @GET("api/v1/secure/profile")
    suspend fun profileWithoutToken(
        @Header(AuthInterceptor.NO_AUTH_HEADER) noAuth: String = "true"
    ): ProfileDto

    @GET("api/v1/secure/dispatch")
    suspend fun dispatchReport(): DispatchReportDto

    @GET("api/v1/secure/admin/users")
    suspend fun adminUsers(): AdminUsersDto

    // Тестовий ресурс, який повертає заданий HTTP-код

    @GET("api/v1/diagnostics/status/{code}")
    suspend fun diagnosticStatus(
        @Path("code") code: Int,
        @Header(AuthInterceptor.NO_AUTH_HEADER) noAuth: String = "true"
    ): DiagnosticResponseDto
}
