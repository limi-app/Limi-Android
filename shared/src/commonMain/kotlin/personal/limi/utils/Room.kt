package personal.limi.utils

import androidx.room.ConstructedBy
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.RoomDatabaseConstructor
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import personal.limi.data.model.LimiHistoryEntity
import personal.limi.platform.ioDispatcher
import personal.limi.utils.room.LimiHistoryDao

const val limiRoomDB = "limi_room.db"

@Database(entities = [LimiHistoryEntity::class], version = 1)
@ConstructedBy(AppDatabaseConstructor::class)
abstract class AppDatabase : RoomDatabase() {
  abstract fun getLimiHistoryDao(): LimiHistoryDao
}

// Room KSP automatically generates the actual constructor for every enabled target.
@Suppress("KotlinNoActualForExpect")
expect object AppDatabaseConstructor : RoomDatabaseConstructor<AppDatabase> {
  override fun initialize(): AppDatabase
}

/** Applies shared Room KMP configuration (bundled SQLite driver and I/O query dispatcher). */
fun buildRoomDatabase(builder: RoomDatabase.Builder<AppDatabase>): AppDatabase =
  builder.setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(ioDispatcher).build()
