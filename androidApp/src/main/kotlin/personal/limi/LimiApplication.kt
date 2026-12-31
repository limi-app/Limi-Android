package personal.limi

import android.app.Application
import personal.limi.utils.DatabaseHolder
import personal.limi.utils.datastore.initializeDataStore
import personal.limi.utils.getRoomDatabase

class LimiApplication : Application() {
  override fun onCreate() {
    super.onCreate()

    initializeDataStore()
    DatabaseHolder.initialize(getRoomDatabase(this))
  }
}
