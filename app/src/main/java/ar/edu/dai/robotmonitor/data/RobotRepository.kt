package ar.edu.dai.robotmonitor.data

import ar.edu.dai.robotmonitor.local.RobotDao
import ar.edu.dai.robotmonitor.local.RobotEntity
import ar.edu.dai.robotmonitor.mock.OperatorSource
import ar.edu.dai.robotmonitor.remote.ApiClient
import ar.edu.dai.robotmonitor.remote.OperationReply
import ar.edu.dai.robotmonitor.remote.RobotDto
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Modelo que usa la app (no depende de Retrofit ni de Room). */
data class Robot(
    val id: String,
    val name: String,
    val sector: String,
    val battery: Int,
    val status: String,
    val updatedAt: Long
) {
    /** Crítico: estado ERROR o batería estrictamente menor a 20 %. */
    val critical: Boolean get() = status == "ERROR" || battery < 20
}

data class OperatorInfo(val origen: String, val name: String, val username: String)

/** La respuesta de la API no tiene la forma esperada: no se guarda nada. */
class FlotaInvalida(motivo: String) : Exception(motivo)

/**
 * Único punto de acceso a datos: Retrofit (mock y operador) y Room.
 * La UI y el ViewModel nunca tocan Retrofit ni Room directamente.
 */
class RobotRepository(private val client: ApiClient, private val dao: RobotDao) {

    /** Fuente de verdad observable de la flota: Room. */
    val robots: Flow<List<Robot>> = dao.observarTodos().map { lista -> lista.map { it.toRobot() } }

    /** null = nunca hubo una consulta exitosa. */
    val ultimaSincronizacion: Flow<Long?> = dao.observarUltimaSincronizacion()

    /**
     * Consulta la flota y reemplaza la copia local de forma atómica.
     * Si falla la comunicación o los datos son inválidos, lanza la excepción y Room no se modifica.
     */
    suspend fun actualizarFlota() {
        val entidades = validar(client.api.obtenerRobots())
        dao.reemplazarFlota(entidades, System.currentTimeMillis())
    }

    suspend fun solicitarOperacion(id: String): OperationReply = client.api.solicitarOperacion(id)

    suspend fun consultarOperador(): OperatorInfo {
        val publico = client.operatorSource() == OperatorSource.PUBLIC
        val api = if (publico) client.publicOperator else client.mockOperator
        val ficha = api.consultarOperador()
        return OperatorInfo(if (publico) "HTTPS público" else "Mock local", ficha.name, ficha.username)
    }

    /** Contadores del mock (GET y POST de flota), útiles para demostrar que no hay pedidos duplicados. */
    fun contadores(): Pair<Int, Int> = client.mock.getCount.get() to client.mock.postCount.get()

    // Gson puede dejar campos en null aunque el tipo de Kotlin diga lo contrario: se valida todo.
    @Suppress("SENSELESS_COMPARISON")
    private fun validar(dtos: List<RobotDto>?): List<RobotEntity> {
        if (dtos == null) throw FlotaInvalida("respuesta vacía")
        return dtos.map { dto ->
            if (dto == null || dto.id == null || dto.id.isBlank()) throw FlotaInvalida("robot sin id")
            if (dto.name == null || dto.sector == null || dto.status == null) throw FlotaInvalida("datos incompletos de ${dto.id}")
            if (dto.battery !in 0..100) throw FlotaInvalida("batería fuera de rango en ${dto.id}")
            if (dto.status !in setOf("IDLE", "WORKING", "ERROR")) throw FlotaInvalida("estado inválido en ${dto.id}")
            RobotEntity(dto.id, dto.name, dto.sector, dto.battery, dto.status, dto.updatedAt)
        }
    }

    private fun RobotEntity.toRobot() = Robot(id, name, sector, battery, status, updatedAt)
}
