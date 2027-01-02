package io.nekohasekai.sagernet.database.preference

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import dev.matrix.roomigrant.GenerateRoomMigrations
import io.nekohasekai.sagernet.Key
import io.nekohasekai.sagernet.SagerNet
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch

@Database(entities = [KeyValuePair::class], version = 1)
@GenerateRoomMigrations
abstract class PublicDatabase : RoomDatabase() {
    companion object {
        internal fun buildDatabase(context: Context): PublicDatabase {
            context.getDatabasePath(Key.DB_PUBLIC).parentFile?.mkdirs()
            return Room.databaseBuilder(context, PublicDatabase::class.java, Key.DB_PUBLIC)
                .setJournalMode(JournalMode.TRUNCATE)
                .allowMainThreadQueries()
                .enableMultiInstanceInvalidation()
                .fallbackToDestructiveMigration()
                .setQueryExecutor { GlobalScope.launch { it.run() } }
                .build()
        }

        val instance by lazy { buildDatabase(SagerNet.application) }

        // Unit tests assign this before any read. Production leaves it null and uses Room.
        @Volatile
        internal var kvPairDaoOverride: KeyValuePair.Dao? = null

        val kvPairDao get() = kvPairDaoOverride ?: instance.keyValuePairDao()
    }

    abstract fun keyValuePairDao(): KeyValuePair.Dao

}
