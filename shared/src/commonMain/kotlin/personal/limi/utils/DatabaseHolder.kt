package personal.limi.utils

/** Singleton holder for the multiplatform Room database instance, initialized by each platform. */
object DatabaseHolder {
  lateinit var database: AppDatabase
    private set

  fun initialize(db: AppDatabase) {
    database = db
  }
}
