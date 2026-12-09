import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

// Ключі API лежать у файлі секретів у корені проєкту, і цей файл є в .gitignore
// Gradle читає ключі під час збірки і передає їх у BuildConfig та в маніфест
// Якщо файлу чи ключа немає, збірка не падає
// У проєкті є два ключі, і обидва читаються з одного файлу секретів
// Підтримуються назви файлу secret.properties та secrets.properties
val secretFile = listOf("secret.properties", "secrets.properties")
    .map { rootProject.file(it) }
    .firstOrNull { it.exists() }
val secretProperties = Properties().apply {
    secretFile?.let { file ->
        // Notepad іноді додає на початок невидимий символ BOM, через який перша назва не знаходиться
        val text = file.readText(Charsets.UTF_8).removePrefix("\uFEFF")
        load(text.reader())
    }
}

fun secretValue(names: List<String>, env: String): String =
    (names.firstNotNullOfOrNull { secretProperties.getProperty(it) } ?: System.getenv(env) ?: "")
        .trim()
        .removeSurrounding("\"")

// Ключ OpenWeatherMap для погоди
val openWeatherApiKey = secretValue(listOf("OPENWEATHER_API_KEY", "OWM_API_KEY", "WEATHER_API_KEY"), "OPENWEATHER_API_KEY")

// Ключ Google Maps SDK для карти об'єктів
val mapsApiKey = secretValue(listOf("MAPS_API_KEY", "GOOGLE_MAPS_API_KEY", "MAPS_KEY", "API_KEY"), "MAPS_API_KEY")

// Повідомлення у вікні Build, щоб одразу було видно, які ключі підхопились
val foundNames = secretProperties.stringPropertyNames()
if (openWeatherApiKey.isBlank()) {
    logger.warn("Ключ OpenWeatherMap не знайдено, погода береться з Open-Meteo (назви у файлі $foundNames)")
} else {
    logger.lifecycle("Ключ OpenWeatherMap підхоплено (${openWeatherApiKey.take(4)}...)")
}
if (mapsApiKey.isBlank()) {
    logger.warn("Ключ Google Maps не знайдено, карта буде порожньою (назви у файлі $foundNames)")
} else {
    logger.lifecycle("Ключ Google Maps підхоплено (${mapsApiKey.take(4)}...)")
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.tetiana.wind_speed_monitoring"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.tetiana.wind_speed_monitoring"
        minSdk = 24
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Ключ API потрапляє в згенерований клас BuildConfig і в маніфест
        buildConfigField("String", "OPENWEATHER_API_KEY", "\"$openWeatherApiKey\"")
        manifestPlaceholders["openWeatherApiKey"] = openWeatherApiKey
        buildConfigField("String", "MAPS_API_KEY", "\"$mapsApiKey\"")
        manifestPlaceholders["MAPS_API_KEY"] = mapsApiKey
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    // У unit-тестах android.util.Log повертає значення за замовчуванням замість винятку
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    buildFeatures {
        compose = true
        buildConfig = true  // потрібен, щоб ключі потрапили в BuildConfig
    }
}

// Версія JVM для Kotlin має збігатися з compileOptions (Java 11)
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
    }
}

dependencies {
    // Усі версії лежать у gradle/libs.versions.toml, тут лише посилання на каталог
    // BOM задає узгоджені версії всіх бібліотек Compose
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)
    implementation(libs.androidx.activity.compose)
    implementation(libs.bundles.compose)

    // Навігація між екранами і ViewModel у Compose
    implementation(libs.androidx.navigation.compose)
    implementation(libs.bundles.lifecycle.compose)

    // Локальна база Room, код DAO генерує ksp під час збірки
    implementation(libs.bundles.room)
    ksp(libs.androidx.room.compiler)

    // Корутини
    implementation(libs.kotlinx.coroutines.android)

    // Робота з REST API, де Retrofit описує запити, Gson розбирає JSON,
    // а OkHttp виконує запити і пропускає їх через Interceptor-и
    implementation(libs.bundles.network)

    // Карта Google Maps для Compose і геолокація через Fused Location Provider
    implementation(libs.bundles.maps)

    // NotificationCompat і ContextCompat для локальних сповіщень
    implementation(libs.androidx.core.ktx)
    // WorkManager планує нагадування, відкладені тривоги і фонову перевірку сенсорів
    implementation(libs.androidx.work.runtime.ktx)
    // MPAndroidChart для лінійних, стовпчикових і комбінованих графіків
    implementation(libs.mpandroidchart)

    debugImplementation(libs.androidx.compose.ui.tooling)
    // Службова Activity, у якій createComposeRule показує екран під час UI-тесту
    debugImplementation(libs.androidx.compose.ui.test.manifest)

    // Unit-тести ViewModel, репозиторіїв і бізнес-логіки на JVM
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    // Інструментальні тести на пристрої: Room у пам'яті та UI-тести Compose
    androidTestImplementation(composeBom)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
