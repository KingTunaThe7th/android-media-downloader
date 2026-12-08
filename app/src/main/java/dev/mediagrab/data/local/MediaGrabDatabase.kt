package dev.mediagrab.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [DownloadEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class MediaGrabDatabase : RoomDatabase() {

    abstract fun downloadDao(): DownloadDao

    companion object {
        private const val NAME = "mediagrab.db"

        fun build(context: Context): MediaGrabDatabase =
            Room.databaseBuilder(context.applicationContext, MediaGrabDatabase::class.java, NAME)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .build()
    }
}
