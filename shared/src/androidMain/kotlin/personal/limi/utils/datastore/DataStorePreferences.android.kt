package personal.limi.utils.datastore

import android.content.Context

/** Android initializer wiring [DataStorePreferences] to the app's private files directory. */
fun Context.initializeDataStore() {
  DataStorePreferences.initialize {
    applicationContext.filesDir.resolve(dataStoreFileName).absolutePath
  }
}
