package personal.limi.utils.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import okio.Path.Companion.toPath
import personal.limi.platform.platformRunBlocking

internal const val dataStoreFileName = "dice.preferences_pb"

/** Cross-platform DataStore Preferences implementation shared across all KMP targets. */
object DataStorePreferences : DataStorePreferencesHelper {
  private lateinit var dataStore: DataStore<Preferences>

  /** Initializes the underlying DataStore once using a platform-supplied file path. */
  fun initialize(producePath: () -> String) {
    if (!::dataStore.isInitialized) {
      dataStore =
        PreferenceDataStoreFactory.createWithPath(produceFile = { producePath().toPath() })
    }
  }

  override suspend fun putString(key: String, value: String) {
    putValue(key, value, ::stringPreferencesKey)
  }

  override fun putStringSync(key: String, value: String) {
    putValueSync(key, value, ::stringPreferencesKey)
  }

  override suspend fun getString(key: String, defaultValue: String): String =
    getValue(key, defaultValue, ::stringPreferencesKey)

  override fun getStringSync(key: String, defaultValue: String): String =
    getValueSync(key, defaultValue, ::stringPreferencesKey)

  override fun getStringFlow(key: String, defaultValue: String): Flow<String> =
    getValueFlow(key, defaultValue, ::stringPreferencesKey)

  override suspend fun putBoolean(key: String, value: Boolean) {
    putValue(key, value, ::booleanPreferencesKey)
  }

  override fun putBooleanSync(key: String, value: Boolean) {
    putValueSync(key, value, ::booleanPreferencesKey)
  }

  override suspend fun getBoolean(key: String, defaultValue: Boolean): Boolean =
    getValue(key, defaultValue, ::booleanPreferencesKey)

  override fun getBooleanSync(key: String, defaultValue: Boolean): Boolean =
    getValueSync(key, defaultValue, ::booleanPreferencesKey)

  override fun getBooleanFlow(key: String, defaultValue: Boolean): Flow<Boolean> =
    getValueFlow(key, defaultValue, ::booleanPreferencesKey)

  override suspend fun putInt(key: String, value: Int) {
    putValue(key, value, ::intPreferencesKey)
  }

  override fun putIntSync(key: String, value: Int) {
    putValueSync(key, value, ::intPreferencesKey)
  }

  override suspend fun getInt(key: String, defaultValue: Int): Int =
    getValue(key, defaultValue, ::intPreferencesKey)

  override fun getIntSync(key: String, defaultValue: Int): Int =
    getValueSync(key, defaultValue, ::intPreferencesKey)

  override fun getIntFlow(key: String, defaultValue: Int): Flow<Int> =
    getValueFlow(key, defaultValue, ::intPreferencesKey)

  override suspend fun putLong(key: String, value: Long) {
    putValue(key, value, ::longPreferencesKey)
  }

  override fun putLongSync(key: String, value: Long) {
    putValueSync(key, value, ::longPreferencesKey)
  }

  override suspend fun getLong(key: String, defaultValue: Long): Long =
    getValue(key, defaultValue, ::longPreferencesKey)

  override fun getLongSync(key: String, defaultValue: Long): Long =
    getValueSync(key, defaultValue, ::longPreferencesKey)

  override fun getLongFlow(key: String, defaultValue: Long): Flow<Long> =
    getValueFlow(key, defaultValue, ::longPreferencesKey)

  override suspend fun putFloat(key: String, value: Float) {
    putValue(key, value, ::floatPreferencesKey)
  }

  override fun putFloatSync(key: String, value: Float) {
    putValueSync(key, value, ::floatPreferencesKey)
  }

  override suspend fun getFloat(key: String, defaultValue: Float): Float =
    getValue(key, defaultValue, ::floatPreferencesKey)

  override fun getFloatSync(key: String, defaultValue: Float): Float =
    getValueSync(key, defaultValue, ::floatPreferencesKey)

  override fun getFloatFlow(key: String, defaultValue: Float): Flow<Float> =
    getValueFlow(key, defaultValue, ::floatPreferencesKey)

  override suspend fun putDouble(key: String, value: Double) {
    putValue(key, value, ::doublePreferencesKey)
  }

  override fun putDoubleSync(key: String, value: Double) {
    putValueSync(key, value, ::doublePreferencesKey)
  }

  override suspend fun getDouble(key: String, defaultValue: Double): Double =
    getValue(key, defaultValue, ::doublePreferencesKey)

  override fun getDoubleSync(key: String, defaultValue: Double): Double =
    getValueSync(key, defaultValue, ::doublePreferencesKey)

  override fun getDoubleFlow(key: String, defaultValue: Double): Flow<Double> =
    getValueFlow(key, defaultValue, ::doublePreferencesKey)

  override suspend fun putStringSet(key: String, value: Set<String>) {
    putValue(key, value, ::stringSetPreferencesKey)
  }

  override fun putStringSetSync(key: String, value: Set<String>) {
    putValueSync(key, value, ::stringSetPreferencesKey)
  }

  override suspend fun getStringSet(key: String, defaultValue: Set<String>): Set<String> =
    getValue(key, defaultValue, ::stringSetPreferencesKey)

  override fun getStringSetSync(key: String, defaultValue: Set<String>): Set<String> =
    getValueSync(key, defaultValue, ::stringSetPreferencesKey)

  override fun getStringSetFlow(key: String, defaultValue: Set<String>): Flow<Set<String>> =
    getValueFlow(key, defaultValue, ::stringSetPreferencesKey)

  override suspend fun clear() {
    dataStore.edit { preferences -> preferences.clear() }
  }

  override fun clearSync() {
    platformRunBlocking { clear() }
  }

  override suspend fun remove(key: String) {
    dataStore.edit { preferences ->
      val keyToRemove = preferences.asMap().keys.firstOrNull { it.name == key }
      if (keyToRemove != null) preferences.remove(keyToRemove)
    }
  }

  override fun removeSync(key: String) {
    platformRunBlocking { remove(key) }
  }

  private suspend inline fun <T> putValue(
    key: String,
    value: T,
    crossinline keyCreator: (String) -> Preferences.Key<T>,
  ) {
    dataStore.edit { preferences -> preferences[keyCreator(key)] = value }
  }

  private inline fun <T> putValueSync(
    key: String,
    value: T,
    crossinline keyCreator: (String) -> Preferences.Key<T>,
  ) {
    platformRunBlocking { putValue(key, value, keyCreator) }
  }

  private suspend inline fun <T> getValue(
    key: String,
    defaultValue: T,
    crossinline keyCreator: (String) -> Preferences.Key<T>,
  ): T = dataStore.data.map { preferences -> preferences[keyCreator(key)] ?: defaultValue }.first()

  private inline fun <T> getValueSync(
    key: String,
    defaultValue: T,
    crossinline keyCreator: (String) -> Preferences.Key<T>,
  ): T = platformRunBlocking { getValue(key, defaultValue, keyCreator) }

  private inline fun <T> getValueFlow(
    key: String,
    defaultValue: T,
    crossinline keyCreator: (String) -> Preferences.Key<T>,
  ): Flow<T> = dataStore.data.map { preferences -> preferences[keyCreator(key)] ?: defaultValue }
}
