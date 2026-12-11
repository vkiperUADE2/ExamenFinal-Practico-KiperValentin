package ar.edu.dai.robotmonitor.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import ar.edu.dai.robotmonitor.RobotApp
import ar.edu.dai.robotmonitor.data.FlotaInvalida
import ar.edu.dai.robotmonitor.data.Robot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import retrofit2.HttpException
import java.net.SocketTimeoutException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

const val BATERIA_MINIMA = 20
const val ANTIGUEDAD_MAXIMA_MS = 30_000L

enum class FleetFilter { TODOS, CRITICOS }

/** Los cuatro estados que pide la consigna, más el caso normal con datos. */
sealed interface FleetStatus {
    data object CargaInicial : FleetStatus
    data class ConDatos(val actualizadoA: Long) : FleetStatus
    data class FlotaVaciaConfirmada(val actualizadoA: Long) : FleetStatus
    data class ErrorSinDatos(val motivo: String) : FleetStatus
    data class ErrorConDatos(val motivo: String, val datosDe: Long) : FleetStatus
}

/** Resultado de la última solicitud de cada robot. */
sealed interface OperationState {
    data object EnCurso : OperationState
    data class Aceptada(val detalle: String) : OperationState
    data class Rechazada(val detalle: String) : OperationState
    data class Desconocida(val motivo: String) : OperationState
}

data class RobotItem(
    val robot: Robot,
    val ageSeconds: Long,
    val motivoBloqueo: String?,        // null = se puede solicitar
    val operacion: OperationState?,
    val aviso: String?                 // motivo de un intento rechazado por la validación del ViewModel
)

data class OperatorUi(val cargando: Boolean = false, val mensaje: String = "Sin consulta")

data class FleetUiState(
    val status: FleetStatus = FleetStatus.CargaInicial,
    val cargando: Boolean = false,
    val filtro: FleetFilter = FleetFilter.TODOS,
    val busqueda: String = "",
    val items: List<RobotItem> = emptyList(),
    val total: Int = 0,
    val operador: OperatorUi = OperatorUi(),
    val getCount: Int = 0,
    val postCount: Int = 0
)

/** Reglas para iniciar una solicitud. Se usan para el botón y también al procesar la acción. */
fun motivoBloqueo(robot: Robot, ahora: Long, operacion: OperationState?): String? {
    val antiguedad = ahora - robot.updatedAt
    return when {
        operacion is OperationState.EnCurso -> "Ya hay una solicitud en curso para ${robot.id}"
        robot.status != "IDLE" -> "Estado ${robot.status}: solo se puede solicitar en IDLE"
        robot.battery < BATERIA_MINIMA -> "Batería ${robot.battery}%: el mínimo es $BATERIA_MINIMA%"
        antiguedad > ANTIGUEDAD_MAXIMA_MS ->
            "Telemetría de ${antiguedad / 1000}s (máximo ${ANTIGUEDAD_MAXIMA_MS / 1000}s): actualizá la flota"
        else -> null
    }
}

class FleetViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val repo = getApplication<RobotApp>().repository

    // Filtro y búsqueda en SavedStateHandle: sobreviven a la rotación (y a la muerte del proceso).
    private val filtro = saved.getStateFlow(KEY_FILTRO, FleetFilter.TODOS)
    private val busqueda = saved.getStateFlow(KEY_BUSQUEDA, "")

    private val cargando = MutableStateFlow(false)
    private val error = MutableStateFlow<String?>(null)
    private val operaciones = MutableStateFlow<Map<String, OperationState>>(emptyMap())
    private val avisos = MutableStateFlow<Map<String, String>>(emptyMap())
    private val operador = MutableStateFlow(OperatorUi())
    private var consulta: Job? = null

    // Flota completa siempre disponible para validar acciones (independiente del filtro y de la UI).
    private val flota = repo.robots.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    // Reloj de 1 s para recalcular la antigüedad de la telemetría (solo corre mientras la UI observa).
    private val reloj = flow { while (true) { emit(System.currentTimeMillis()); delay(1_000) } }

    // Room todavía no respondió = null (pantalla de carga inicial).
    private val guardado = combine(repo.robots, repo.ultimaSincronizacion) { robots, sync -> Guardado(robots, sync) }

    private val controles = combine(filtro, busqueda, cargando, error) { f, b, c, e -> Controles(f, b, c, e) }

    private val acciones = combine(operaciones, avisos, operador) { o, a, op -> Acciones(o, a, op) }

    val state: StateFlow<FleetUiState> = combine(guardado, controles, acciones, reloj) { g, c, a, ahora ->
        val (gets, posts) = repo.contadores()
        val visibles = g.robots
            .filter { c.busqueda.isBlank() || it.name.contains(c.busqueda, true) || it.id.contains(c.busqueda, true) }
            .filter { c.filtro == FleetFilter.TODOS || it.critical }
        FleetUiState(
            status = estado(g, c),
            cargando = c.cargando,
            filtro = c.filtro,
            busqueda = c.busqueda,
            items = visibles.map { robot ->
                val op = a.operaciones[robot.id]
                RobotItem(robot, ((ahora - robot.updatedAt) / 1000).coerceAtLeast(0),
                    motivoBloqueo(robot, ahora, op), op, a.avisos[robot.id])
            },
            total = g.robots.size,
            operador = a.operador,
            getCount = gets,
            postCount = posts
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FleetUiState())

    init {
        // Carga inicial controlada: una vez por ViewModel, no en cada recomposición ni al rotar.
        actualizar()
    }

    fun actualizar() {
        if (consulta?.isActive == true) return    // evita consultas simultáneas
        consulta = viewModelScope.launch {
            cargando.value = true
            try {
                repo.actualizarFlota()
                error.value = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error.value = describir(e)        // Room no se tocó: se conserva la última flota válida
            } finally {
                cargando.value = false
            }
        }
    }

    fun cambiarFiltro(nuevo: FleetFilter) { saved[KEY_FILTRO] = nuevo }
    fun cambiarBusqueda(texto: String) { saved[KEY_BUSQUEDA] = texto }

    fun solicitarOperacion(id: String) {
        // Validación al procesar la acción, independiente de que el botón esté habilitado.
        val robot = flota.value.firstOrNull { it.id == id }
        val motivo = if (robot == null) "El robot $id no está en la flota actual"
        else motivoBloqueo(robot, System.currentTimeMillis(), operaciones.value[id])
        if (motivo != null) {
            avisos.update { it + (id to motivo) }
            return
        }
        avisos.update { it - id }
        // Se marca EnCurso antes de lanzar: un segundo toque ya encuentra la solicitud en curso.
        operaciones.update { it + (id to OperationState.EnCurso) }
        // viewModelScope: la solicitud sigue durante la rotación y su resultado queda guardado.
        viewModelScope.launch {
            val resultado = try {
                val reply = repo.solicitarOperacion(id)
                if (reply.accepted) OperationState.Aceptada(reply.detail) else OperationState.Rechazada(reply.detail)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No hubo respuesta: no se sabe si el gateway la recibió. No se reenvía automáticamente.
                OperationState.Desconocida(describir(e))
            }
            operaciones.update { it + (id to resultado) }
        }
    }

    fun consultarOperador() {
        if (operador.value.cargando) return
        operador.value = OperatorUi(true, "Consultando operador...")
        viewModelScope.launch {
            val mensaje = try {
                val info = repo.consultarOperador()
                "${info.origen}: ${info.name} (${info.username})"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "No se pudo consultar el operador (${describir(e)})."
            }
            operador.value = OperatorUi(false, mensaje)
        }
    }

    private fun estado(g: Guardado?, c: Controles): FleetStatus {
        if (g == null) return FleetStatus.CargaInicial
        val sync = g.ultimaSincronizacion
        return when {
            sync == null && c.error != null && !c.cargando -> FleetStatus.ErrorSinDatos(c.error)
            sync == null -> FleetStatus.CargaInicial
            c.error != null -> FleetStatus.ErrorConDatos(c.error, sync)
            g.robots.isEmpty() -> FleetStatus.FlotaVaciaConfirmada(sync)
            else -> FleetStatus.ConDatos(sync)
        }
    }

    private fun describir(e: Exception): String = when (e) {
        is HttpException -> "HTTP ${e.code()}"
        is SocketTimeoutException -> "tiempo de espera agotado"
        is FlotaInvalida -> "datos inválidos: ${e.message}"
        else -> e.message ?: e.javaClass.simpleName
    }

    private data class Guardado(val robots: List<Robot>, val ultimaSincronizacion: Long?)
    private data class Controles(val filtro: FleetFilter, val busqueda: String, val cargando: Boolean, val error: String?)
    private data class Acciones(val operaciones: Map<String, OperationState>, val avisos: Map<String, String>, val operador: OperatorUi)

    private companion object {
        const val KEY_FILTRO = "filtro"
        const val KEY_BUSQUEDA = "busqueda"
    }
}

fun hora(millis: Long): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(millis))
