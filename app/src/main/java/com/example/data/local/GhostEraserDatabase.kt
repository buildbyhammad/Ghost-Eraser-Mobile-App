package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        VideoProjectEntity::class,
        TextMaskRegionEntity::class,
        DownloadTaskEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class GhostEraserDatabase : RoomDatabase() {
    abstract fun ghostEraserDao(): GhostEraserDao

    companion object {
        @Volatile
        private var INSTANCE: GhostEraserDatabase? = null

        fun getInstance(context: Context): GhostEraserDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    GhostEraserDatabase::class.java,
                    "ghost_eraser_studio.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
