package personal.limi.utils

import android.content.Context
import androidx.room.Room

/** Creates the Android [AppDatabase] instance backed by the shared [buildRoomDatabase] setup. */
fun getRoomDatabase(context: Context): AppDatabase =
  buildRoomDatabase(
    Room.databaseBuilder(
      context.applicationContext,
      AppDatabase::class.java,
      limiRoomDB,
    ),
  )
