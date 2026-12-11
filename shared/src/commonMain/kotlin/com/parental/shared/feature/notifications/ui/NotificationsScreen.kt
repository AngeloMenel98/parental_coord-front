package com.parental.shared.feature.notifications.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.parental.shared.core.ui.components.AppTopBar
import com.parental.shared.core.ui.components.ContentListSkeleton
import com.parental.shared.core.ui.components.EmptyContentState
import com.parental.shared.core.ui.components.LoadMoreRow
import com.parental.shared.core.ui.theme.Spacing
import com.parental.shared.core.util.formatRelativeTime
import com.parental.shared.feature.notifications.domain.model.NotificationItem

/**
 * Centro de notificaciones (slice 4): lista paginada de **no leídas**, eliminar una
 * y "borrar todas".
 *
 * Decisión de producto (2026-10-31): "eliminar" NO borra filas — el backend no
 * tiene delete y el doc de la wave fija que eliminar = marcar leída. Como el
 * listado se pide con `unreadOnly=true`, lo marcado desaparece de la vista y no
 * vuelve al refrescar. Consecuencia asumida: las leídas no se pueden volver a ver
 * (no hay endpoint de "marcar como no leída"), así que NO hay "Deshacer": un undo
 * sólo local que se pierde al refrescar sería una promesa falsa.
 *
 * Sin WebSocket ni push: la pantalla se refresca al abrirse, a mano (botón de la
 * barra) y cuando el poller del badge trae un conteo nuevo. El copy va en
 * castellano porque TODA la UI de esta app lo está (no hay recursos i18n).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationsScreen(
    viewModel: NotificationsViewModel,
    onBack: () -> Unit,
    /**
     * S12 · G-1/G-2 — la barra global lleva la salida en TODAS las vistas. Esta pantalla
     * es una sub-vista de Home, así que la recibe desde `App.kt` igual que las demás.
     */
    onLogout: () -> Unit = {},
    /**
     * Slice 3: deep-link de una notificación de actividad. Con `refEntityType ==
     * "activity"` y `refEntityId` presente, el toque de la fila navega a ese id;
     * `App.kt` lo traduce a pestaña Activities + sheet de detalle. Para notificaciones
     * de otro tipo el toque sólo las marca leídas (no hay a dónde ir).
     */
    onOpenActivity: (String) -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    // N-9: "borrar todas" es irreversible para el usuario, así que pide confirmación.
    var showDeleteAllDialog by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.snackbarMessage) {
        val message = uiState.snackbarMessage
        if (message != null) {
            snackbarHostState.showSnackbar(message)
            viewModel.consumeSnackbar()
        }
    }

    if (showDeleteAllDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteAllDialog = false },
            title = { Text("¿Borrar todas las notificaciones?") },
            text = {
                Text("Se van a marcar como leídas y no van a volver a aparecer en esta lista.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteAllDialog = false
                        viewModel.markAllRead()
                    },
                ) {
                    Text("Borrar todas")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteAllDialog = false }) {
                    Text("Cancelar")
                }
            },
        )
    }

    Scaffold(
        topBar = {
            // S12 · La barra global, con la flecha de vuelta como `navigationIcon`. Sin
            // campana: esta vista YA es la lista de notificaciones, así que una campana
            // acá abriría la pantalla en la que el usuario está. El resto de las
            // acciones ("Marcar todas", refrescar) sigue siendo de esta pantalla.
            AppTopBar(
                title = "Notificaciones",
                onLogout = onLogout,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Volver",
                        )
                    }
                },
                actions = {
                    // G-2 · "íconos solamente". Bajo la bandeja de no leídas, "marcar
                    // todas" y "borrar todas" son la misma operación, así que el ícono
                    // honesto es el tacho, no el doble tilde.
                    IconButton(
                        onClick = { showDeleteAllDialog = true },
                        enabled = !uiState.isMarkingAll && uiState.items.isNotEmpty(),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Borrar todas las notificaciones",
                        )
                    }
                    // Sin botón de refrescar: el pull-to-refresh de la lista cubre esa
                    // acción (slice 3) y un ícono que duplica un gesto de sobra se va.
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            val error = uiState.error
            when {
                uiState.isLoading -> ContentListSkeleton("Cargando notificaciones")

                error != null && uiState.items.isEmpty() -> EmptyContentState(
                    title = "No pudimos cargar las notificaciones",
                    message = error,
                    modifier = Modifier.fillMaxSize(),
                    actionLabel = "Reintentar",
                    onAction = { viewModel.refresh() },
                )

                uiState.items.isEmpty() -> EmptyContentState(
                    title = "No tenés notificaciones nuevas",
                    message = "Cuando haya novedades en tu coordinación van a aparecer acá. " +
                        "Las que ya leíste no se vuelven a mostrar.",
                    modifier = Modifier.fillMaxSize(),
                )

                else -> PullToRefreshBox(
                    isRefreshing = uiState.isRefreshing,
                    onRefresh = { viewModel.refresh() },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    val listState = rememberLazyListState()
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(Spacing.lg),
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                        state = listState,
                    ) {
                        items(uiState.items, key = { it.id }) { item ->
                            NotificationRow(
                                item = item,
                                isMarking = item.id in uiState.readingIds,
                                onDelete = { viewModel.markRead(item.id) },
                                onOpen = {
                                    if (
                                        item.refEntityType == "activity" &&
                                        item.refEntityId != null
                                    ) {
                                        onOpenActivity(item.refEntityId!!)
                                        viewModel.markRead(item.id)
                                    } else {
                                        // Sin destino de actividad: el toque conserva el
                                        // comportamiento previo de marcar leída.
                                        viewModel.markRead(item.id)
                                    }
                                },
                            )
                        }

                        if (uiState.canLoadMore) {
                            item(key = "load-more") {
                                // S5 · fila compartida con trigger por fin de scroll;
                                // el botón queda como fallback de tap accesible.
                                LoadMoreRow(
                                    isLoading = uiState.isLoadingMore,
                                    onLoadMore = { viewModel.loadMore() },
                                    listState = listState,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Una fila de la bandeja. Toda fila que llega acá está SIN leer (`unreadOnly=true`).
 *
 * Slice 3: el TOQUE abre el destino de la actividad y el swipe a la IZQUIERDA elimina
 * (marca leída) — el ícono de tacho fijo de la fila ya no existe. El fondo rojo con el
 * tacho es la accion de confirmación del `SwipeToDismissBox`; si la request falla, el
 * VM mantiene la fila y el `LaunchedEffect` la devuelve a su lugar.
 */
@Composable
private fun NotificationRow(
    item: NotificationItem,
    isMarking: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val dismissState = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            // Sólo la izq → der es dismiss; el gesto opuesto rebota.
            if (value == SwipeToDismissBoxValue.EndToStart) {
                onDelete()
                true
            } else {
                false
            }
        },
    )

    // Si la request falló, la fila sigue en la lista pero quedó deslizada a un lado:
    // al terminar el vuelo (isMarking vuelve a false) la devolvemos a su lugar.
    LaunchedEffect(item.id, isMarking) {
        if (!isMarking && dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
            dismissState.snapTo(SwipeToDismissBoxValue.Settled)
        }
    }

    SwipeToDismissBox(
        state = dismissState,
        enableDismissFromStartToEnd = false,
        backgroundContent = {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.errorContainer),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Delete,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .padding(end = Spacing.lg)
                        // El tacho se hace visible proporcional al deslizamiento y se
                        // desvanece durante el vuelo de la request (la fila va a salir).
                        .graphicsLayer {
                            val maxOffset = size.width.takeIf { it > 0f } ?: 1f
                            val fraction = (dismissState.requireOffset() / maxOffset)
                                .coerceIn(0f, 1f)
                            alpha = if (isMarking) 1f - fraction else fraction
                            scaleX = 0.6f + (0.4f * fraction)
                            scaleY = scaleX
                        },
                )
            }
        },
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.medium)
                .semantics { stateDescription = if (isMarking) "Abriendo" else "Sin leer" }
                .clickable(enabled = !isMarking, onClick = onOpen),
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = MaterialTheme.shapes.medium,
        ) {
            Row(modifier = Modifier.padding(Spacing.md)) {
                UnreadDot(isUnread = true)
                Spacer(modifier = Modifier.width(Spacing.md))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(modifier = Modifier.height(Spacing.xs))
                    Text(
                        text = item.body,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(Spacing.xxs))
                    Text(
                        text = formatRelativeTime(item.createdAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun UnreadDot(isUnread: Boolean) {
    Box(
        modifier = Modifier
            .padding(top = 6.dp)
            .size(8.dp)
            .clip(CircleShape)
            .background(
                if (isUnread) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surface
                },
            ),
    )
}
