package com.tetiana.wind_speed_monitoring.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.tetiana.wind_speed_monitoring.data.local.dao.FarmDao
import com.tetiana.wind_speed_monitoring.data.local.dao.MeasurementDao
import com.tetiana.wind_speed_monitoring.data.local.dao.TurbineDao
import com.tetiana.wind_speed_monitoring.data.local.dao.WeatherCacheDao
import com.tetiana.wind_speed_monitoring.data.local.entity.MeasurementEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.TurbineEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.WeatherCacheEntity
import com.tetiana.wind_speed_monitoring.data.local.entity.WindFarmEntity

// База Room як єдина точка доступу до SQLite
// Вона існує в одному екземплярі, бо відкривати кілька з'єднань з однією базою дорого і небезпечно
@Database(
    entities = [WindFarmEntity::class, TurbineEntity::class, MeasurementEntity::class, WeatherCacheEntity::class],
    // У другій версії додано координати станцій і таблицю офлайн-кешу погоди
    // У третій версії база перестворюється з тижнем демо-даних для графіків енергії
    version = 3,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class WindDatabase : RoomDatabase() {

    abstract fun farmDao(): FarmDao
    abstract fun turbineDao(): TurbineDao
    abstract fun measurementDao(): MeasurementDao
    abstract fun weatherCacheDao(): WeatherCacheDao

    companion object {
        @Volatile
        private var INSTANCE: WindDatabase? = null

        // Подвійна перевірка гарантує, що з різних потоків створиться лише один екземпляр
        fun getInstance(context: Context): WindDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    WindDatabase::class.java,
                    "wind_monitoring.db"
                )
                    // У навчальному проєкті при зміні схеми база просто створюється заново
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
    }
}