package ar.edu.dai.robotmonitor

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ar.edu.dai.robotmonitor.ui.*

class MainActivity : ComponentActivity() {
    private val viewModel: FleetViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF174C72))) {
                // Recolección compatible con el ciclo de vida: se pausa cuando la Activity no está visible.
                val state by viewModel.state.collectAsStateWithLifecycle()
                RobotScreen(
                    state = state,
                    onActualizar = viewModel::actualizar,
                    onFiltro = viewModel::cambiarFiltro,
                    onBusqueda = viewModel::cambiarBusqueda,
                    onSolicitar = viewModel::solicitarOperacion,
                    onConsultarOperador = viewModel::consultarOperador
                )
            }
        }
    }
}

/** UI sin lógica de datos: dibuja el estado y comunica acciones al ViewModel. */
@Composable
fun RobotScreen(
    state: FleetUiState,
    onActualizar: () -> Unit,
    onFiltro: (FleetFilter) -> Unit,
    onBusqueda: (String) -> Unit,
    onSolicitar: (String) -> Unit,
    onConsultarOperador: () -> Unit
) {
    Scaffold { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text("Robot Operations Monitor", style = MaterialTheme.typography.headlineSmall)
                Text("Consultas de flota: GET ${state.getCount} · POST ${state.postCount}",
                    style = MaterialTheme.typography.labelMedium)
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("Operador", style = MaterialTheme.typography.titleSmall)
                        OutlinedButton(onClick = onConsultarOperador, enabled = !state.operador.cargando) {
                            Text("Consultar operador")
                        }
                        if (state.operador.cargando) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(state.operador.mensaje, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                OutlinedTextField(value = state.busqueda, onValueChange = onBusqueda,
                    label = { Text("Buscar por nombre o ID") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
            }
            item {
                Button(onClick = onActualizar, enabled = !state.cargando, modifier = Modifier.fillMaxWidth()) {
                    Text("Actualizar")
                }
                if (state.cargando) LinearProgressIndicator(Modifier.fillMaxWidth())
                EstadoFlota(state.status)
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = state.filtro == FleetFilter.TODOS,
                        onClick = { onFiltro(FleetFilter.TODOS) }, label = { Text("Todos") })
                    FilterChip(selected = state.filtro == FleetFilter.CRITICOS,
                        onClick = { onFiltro(FleetFilter.CRITICOS) },
                        label = { Text("Críticos (ERROR o batería < 20%)") })
                }
            }
            item {
                Text("Robots: ${state.items.size} de ${state.total}", style = MaterialTheme.typography.titleMedium)
            }
            items(state.items, key = { it.robot.id }) { item ->
                RobotCard(item, onSolicitar = { onSolicitar(item.robot.id) })
            }
        }
    }
}

@Composable
private fun EstadoFlota(status: FleetStatus) {
    val (texto, error) = when (status) {
        FleetStatus.CargaInicial -> "Cargando flota..." to false
        is FleetStatus.ConDatos -> "Flota actualizada a las ${hora(status.actualizadoA)}" to false
        is FleetStatus.FlotaVaciaConfirmada ->
            "Flota vacía confirmada: la consulta de las ${hora(status.actualizadoA)} no informó robots." to false
        is FleetStatus.ErrorSinDatos ->
            "No se pudo obtener la flota (${status.motivo}) y no hay datos guardados. Tocá Actualizar para reintentar." to true
        is FleetStatus.ErrorConDatos ->
            "Error de comunicación (${status.motivo}). Se muestran los datos guardados de las ${hora(status.datosDe)}." to true
    }
    Text(texto, color = if (error) MaterialTheme.colorScheme.error else Color.Unspecified,
        style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun RobotCard(item: RobotItem, onSolicitar: () -> Unit) {
    val robot = item.robot
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("${robot.id} · ${robot.name}" + if (robot.critical) " · CRÍTICO" else "",
                style = MaterialTheme.typography.titleMedium,
                color = if (robot.critical) MaterialTheme.colorScheme.error else Color.Unspecified)
            Text("Sector: ${robot.sector}")
            Text("Batería: ${robot.battery}% · Estado: ${robot.status}")
            LinearProgressIndicator(progress = (robot.battery / 100f).coerceIn(0f, 1f),
                modifier = Modifier.fillMaxWidth())
            Text("Telemetría de hace ${item.ageSeconds}s", style = MaterialTheme.typography.bodySmall)
            // El botón refleja la regla, pero el ViewModel vuelve a validar al procesar la acción.
            Button(onClick = onSolicitar, enabled = item.motivoBloqueo == null, modifier = Modifier.fillMaxWidth()) {
                Text("Solicitar operación")
            }
            item.motivoBloqueo?.let {
                Text("No se puede solicitar: $it", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }
            item.aviso?.let {
                Text("Solicitud no enviada: $it", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error)
            }
            item.operacion?.let { Text(textoOperacion(it), style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

private fun textoOperacion(op: OperationState): String = when (op) {
    OperationState.EnCurso -> "Solicitud en curso..."
    is OperationState.Aceptada -> "Solicitud aceptada: ${op.detalle}. (No confirma la ejecución física.)"
    is OperationState.Rechazada -> "Solicitud rechazada: ${op.detalle}."
    is OperationState.Desconocida ->
        "Resultado desconocido (${op.motivo}): no se sabe si el gateway la recibió. Verificá el robot antes de volver a solicitar."
}
