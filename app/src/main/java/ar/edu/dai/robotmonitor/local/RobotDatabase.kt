package ar.edu.dai.robotmonitor.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "robots")
data class RobotEntity(
    @PrimaryKey val id: String,
    val name: String,
    val sector: String,
    val battery: Int,
    val status: String,
    val updatedAt: Long
)

/**
 * Una sola fila (id = 1): momento de la última consulta exitosa.
 * Distingue "nunca se obtuvo la flota" de "la flota confirmada está vacía".
 */
@Entity(tableName = "sync_info")
data class SyncInfo(@PrimaryKey val id: Int = 1, val lastSuccessAt: Long)

@Dao
abstract class RobotDao {
    @Query("SELECT * FROM robots ORDER BY id")
    abstract fun observarTodos(): Flow<List<RobotEntity>>

    @Query("SELECT lastSuccessAt FROM sync_info WHERE id = 1")
    abstract fun observarUltimaSincronizacion(): Flow<Long?>

    @Query("DELETE FROM robots")
    protected abstract suspend fun eliminarTodos()

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract suspend fun insertarTodos(robots: List<RobotEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun guardarSincronizacion(info: SyncInfo)

    /**
     * Cada respuesta exitosa es la flota completa: se reemplaza todo en una transacción.
     * Si algo falla (por ejemplo un id duplicado), se revierte y queda la última flota válida.
     */
    @Transaction
    open suspend fun reemplazarFlota(robots: List<RobotEntity>, momento: Long) {
        eliminarTodos()
        insertarTodos(robots)
        guardarSincronizacion(SyncInfo(lastSuccessAt = momento))
    }
}

@Database(entities = [RobotEntity::class, SyncInfo::class], version = 1, exportSchema = false)
abstract class RobotDatabase : RoomDatabase() {
    abstract fun robotDao(): RobotDao

    companion object {
        @Volatile private var instance: RobotDatabase? = null
        fun get(context: Context): RobotDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext,
                RobotDatabase::class.java, "robots.db").build().also { instance = it }
        }
    }
}
