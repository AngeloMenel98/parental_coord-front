package com.parental.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.parental.shared.core.error.ApiResult
import com.parental.shared.core.network.CategoriesApi
import com.parental.shared.core.network.realtime.RealtimeConnectionManager
import com.parental.shared.core.ui.components.BottomNavBar
import com.parental.shared.core.ui.theme.ParentalCoordinationTheme
import com.parental.shared.core.ui.theme.ThemeController
import com.parental.shared.feature.activities.data.remote.ActivitiesApi
import com.parental.shared.feature.activities.ui.ActividadesScreen
import com.parental.shared.feature.activities.ui.ActividadesViewModel
import com.parental.shared.feature.admin.data.remote.AdminApi
import com.parental.shared.feature.auth.ui.ChangePasswordScreen
import com.parental.shared.feature.auth.ui.ChangePasswordViewModel
import com.parental.shared.feature.admin.ui.AdminScreen
import com.parental.shared.feature.admin.ui.AdminViewModel
import com.parental.shared.feature.auth.data.remote.AuthApi
import com.parental.shared.feature.auth.domain.repository.IAuthRepository
import com.parental.shared.feature.auth.ui.LoginScreen
import com.parental.shared.feature.auth.ui.LoginViewModel
import com.parental.shared.feature.bonds.data.remote.BondsApi
import com.parental.shared.feature.expenses.data.remote.ExpensesApi
import com.parental.shared.feature.expenses.ui.ExpensesScreen
import com.parental.shared.feature.expenses.ui.ExpensesViewModel
import com.parental.shared.feature.home.ui.HomeScreen
import com.parental.shared.feature.home.ui.HomeViewModel
import com.parental.shared.feature.notifications.data.remote.NotificationsApi
import com.parental.shared.feature.notifications.ui.NotificationsScreen
import com.parental.shared.feature.notifications.ui.NotificationsViewModel
import com.parental.shared.feature.notifications.ui.UnreadBadge
import com.parental.shared.feature.notifications.ui.UnreadCountPoller
import com.parental.shared.feature.session.data.SessionManager
import com.parental.shared.feature.auth.ui.BOND_DERIVATION_ATTEMPTS
import com.parental.shared.feature.thirdparty.ui.ThirdPartiesScreen
import com.parental.shared.feature.thirdparty.ui.ThirdPartiesViewModel
import com.parental.shared.feature.thirdparty.ui.ThirdPartyRoot
import com.parental.shared.feature.thirdparty.data.remote.ThirdPartiesApi
import com.parental.shared.feature.auth.ui.deriveBondWithRetry
import com.parental.shared.platform.Platform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import io.ktor.client.HttpClient
import org.koin.compose.KoinContext
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

private sealed class Screen(val route: String) {
    data object Login : Screen("login")

    /**
     * La hoja de cambio obligatorio de contraseña (S2). No es una pantalla del recorrido:
     * mientras `mustChangePassword` esté encendido es la ÚNICA, y por eso se resuelve antes
     * que el rol.
     */
    data object ChangePassword : Screen("change_password")
    data object Home : Screen("home")
    data object Admin : Screen("admin")
    data object ThirdParty : Screen("third_party")
}

/**
 * Dueño de los ViewModels de la sesión actual. Vive como ViewModel de la
 * Activity (sobrevive a rotaciones) y se vacía en el logout para que el
 * próximo usuario no herede VMs ni datos del anterior.
 */
private class SessionViewModelStoreOwner : ViewModel(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()

    fun reset() = viewModelStore.clear()

    override fun onCleared() = viewModelStore.clear()
}

/**
 * S3 · Dueño de los ViewModels de las PESTAÑAS del Home (activities, expenses,
 * thirdparty). Vive a nivel de la rama Home —no de cada rama de tab— para que un
 * cambio de pestaña NO destruya ni vuelva a fetchar: el usuario vuelve y encuentra
 * el scroll, los filtros y el detalle abierta tal como los dejó.
 *
 * Reglas (testeadas en `RetainedTabViewModelsTest`):
 *
 * 1. Misma identidad (bondId, currentUserId) ⇒ la MISMA instancia; el VM se crea
 *    LA PRIMERA VEZ que su pestaña se muestra (ningún refetch fantasma de pestañas
 *    nunca visitadas) y se retiene después.
 * 2. Cambio de identidad ⇒ TODOS los VM de la identidad anterior se destruyen
 *    (exactamente un destroy() por VM) y ninguno se reutiliza: `bondId` y
 *    `currentUserId` pueden cambiar a mitad de sesión (backfill, re-derivación) y
 *    los constructores los capturan.
 * 3. Fin de sesión ([destroyAll]) ⇒ los tres destruidos y limpiados.
 *
 * ⚠ NO keyeado por token a propósito: el refresh silencioso (T5) rota el access
 * token en vivo, y recrear los VM por eso tiraría el estado que S3 quiere
 * conservar. El token del request lo refirma `SessionAuth` desde
 * `tokenProvider` en cada envío, así que el que capture el factory sólo alimenta
 * el primer envío y un token viejo se rescata con el refresh silencioso.
 *
 * La salida de la rama Home (logout, cambio de rol, sesión vencida) destruye por
 * el `DisposableEffect` de `AppContent`; el cambio de identidad destruye aquí.
 */
internal class RetainedTabViewModels(
    private val createActivities: (bondId: String, currentUserId: String, token: String) -> ActividadesViewModel,
    private val createExpenses: (bondId: String, token: String) -> ExpensesViewModel,
    private val createThirdParties: (bondId: String, token: String) -> ThirdPartiesViewModel,
) {
    /** Identidad para la que se retienen los VM actuales; `null` = todavía no hay ninguno. */
    private var identity: Pair<String?, String?>? = null

    private var activities: ActividadesViewModel? = null
    private var expenses: ExpensesViewModel? = null
    private var thirdParties: ThirdPartiesViewModel? = null

    fun activities(bondId: String, currentUserId: String?, token: String): ActividadesViewModel {
        switchTo(bondId, currentUserId)
        return activities ?: createActivities(bondId, currentUserId ?: "", token).also { activities = it }
    }

    fun expenses(bondId: String, currentUserId: String?, token: String): ExpensesViewModel {
        switchTo(bondId, currentUserId)
        return expenses ?: createExpenses(bondId, token).also { expenses = it }
    }

    fun thirdParties(bondId: String, currentUserId: String?, token: String): ThirdPartiesViewModel {
        switchTo(bondId, currentUserId)
        return thirdParties ?: createThirdParties(bondId, token).also { thirdParties = it }
    }

    private fun switchTo(bondId: String?, currentUserId: String?) {
        val next = bondId to currentUserId
        if (identity != null && identity != next) destroyAll()
        identity = next
    }

    /** Destruye TODOS los VM retenidos, cada uno UNA sola vez, y borra las referencias. */
    fun destroyAll() {
        activities?.destroy()
        activities = null
        expenses?.destroy()
        expenses = null
        thirdParties?.destroy()
        thirdParties = null
        identity = null
    }
}

@Composable
fun App() {
    KoinContext {
        // Singletons de Koin: la sesión ya viene restaurada desde el storage.
        val sessionManager = koinInject<SessionManager>()
        val authApi = koinInject<AuthApi>()
        val bondsApi = koinInject<BondsApi>()
        val thirdPartiesApi = koinInject<ThirdPartiesApi>()

        LaunchedEffect(Unit) {
            // Legacy sessions (pre userId) — backfill via GET /auth/me so the
            // activities confirm-affordance visibility rule can evaluate.
            if (sessionManager.token != null && sessionManager.userId == null) {
                when (val me = authApi.me()) {
                    is ApiResult.Success -> sessionManager.updateUserId(me.data.id)
                    is ApiResult.Error -> Unit // degrade safely: no confirm affordance until re-login
                }
            }
            // El rol en el vínculo se deriva al loguear, pero una sesión restaurada de una
            // versión anterior no lo tiene; sin él la app caería en el Home de los
            // progenitores con los datos de todo el vínculo (S5). Se deriva del vínculo
            // guardado y, si no hay ninguno, queda `null`: el `else` ya es el Home de siempre,
            // que es la degradación segura. Es la derivación de develop portada token-free
            // ([deriveBondWithRetry]): también repone `bondId` (y para el tercero restaurado
            // consulta el propio grant, S5).
            val restoredToken = sessionManager.token
            if (restoredToken != null && sessionManager.bondRole == null && sessionManager.userId != null) {
                sessionManager.deriveBondWithRetry(bondsApi, thirdPartiesApi)
            }
        }

        val sessionOwner = viewModel { SessionViewModelStoreOwner() }

        // El interruptor sol/luna del Inicio elige el tema; sin decisión explícita manda el
        // sistema. El controlador guarda la DECISIÓN y se resuelve en cada composición, así
        // que un cambio de tema del sistema se refleja sin recrear nada.
        val themeController = remember { ThemeController() }
        val systemDark = isSystemInDarkTheme()
        val darkTheme = themeController.resolve(systemDark)

        // ADR-10: un único wrap del tema en commonMain — Android hoy, iOS hereda.
        ParentalCoordinationTheme(darkTheme = darkTheme) {
            CompositionLocalProvider(LocalViewModelStoreOwner provides sessionOwner) {
                AppContent(
                    sessionManager = sessionManager,
                    isDarkTheme = darkTheme,
                    onToggleTheme = { themeController.toggle(systemDark) },
                    onSessionEnded = sessionOwner::reset,
                )
            }
        }
    }
}

/**
 * Contenido de la app (ADR-10): el bloque `when` existente se movió verbatim
 * desde App() — los `return` tempranos son legales dentro de una composable
 * función (los lambdas no-inline no los permitirían). Cero delta de layout.
 */
@Composable
private fun AppContent(
    sessionManager: SessionManager,
    isDarkTheme: Boolean = false,
    onToggleTheme: (() -> Unit)? = null,
    onSessionEnded: () -> Unit,
) {
    val authRepository = koinInject<IAuthRepository>()

    // S12 · G-3 — la salida vive en la barra global de todas las vistas, así que el
    // efecto es UNO solo: no hay dos lambdas que puedan divergir.
    val onLogout: () -> Unit = {
        authRepository.logout()
        sessionManager.clear()
        onSessionEnded()
    }

    // Token vencido/revocado (401 en un request autenticado) → mismo camino que el logout manual.
    LaunchedEffect(sessionManager) {
        sessionManager.sessionExpired.collect {
            if (sessionManager.isLoggedIn) onLogout()
        }
    }

    // Snapshot reactivo de la sesión: cualquier cambio (login, backfill, logout) recompone.
    val session by sessionManager.state.collectAsStateWithLifecycle()

    /**
     * Scope de la SESIÓN, no de una rama: el trabajo que sigue después de cambiar la
     * contraseña obligatoria tiene que sobrevivir a que esa rama se desmonte — es
     * exactamente lo que pasa cuando el flag se apaga.
     */
    val sessionScope = rememberCoroutineScope()

    /**
     * Dueño único de la derivación del vínculo al salir del cambio obligatorio (S2/R3-001).
     * Se recuerda a nivel de sesión —y no en la hoja— justamente porque la hoja se desmonta
     * cuando el flag se apaga, que es el último paso de la derivación.
     */
    val bondsApi = koinInject<BondsApi>()
    val thirdPartiesApi = koinInject<ThirdPartiesApi>()
    val bondDerivation = remember(sessionManager, sessionScope, bondsApi, thirdPartiesApi) {
        BondDerivationCoordinator(sessionManager, sessionScope, bondsApi, thirdPartiesApi)
    }

    val currentScreen = if (session.loginPending) {
        // Login in progress (bonds fetch pending) — keep on Login screen
        Screen.Login
    } else if (session.isLoggedIn) {
        when {
            // S2 · el bloqueo gana sobre el rol: da igual si es admin, progenitor o
            // tercero, con una contraseña provisoria el back responde 403 en todas las
            // rutas autenticadas. Se resuelve ANTES de `role`/`bondRole` para que ninguna
            // vista con datos llegue a montarse. Cuando el flag se apaga, este mismo
            // `when` recalcula y cae en el destino real sin ninguna navegación explícita.
            session.mustChangePassword -> Screen.ChangePassword
            session.role == "admin" -> Screen.Admin
            // S1/S5: el tercero temporal tiene su propio árbol. El `systemRole` sigue
            // siendo `user`; lo que decide acá es el rol DENTRO del vínculo.
            session.bondRole == "third_party" -> Screen.ThirdParty
            else -> Screen.Home
        }
    } else {
        Screen.Login
    }

    when (currentScreen) {
        Screen.Login -> {
            // El flujo de login vive en el VM (sobrevive a rotaciones); al
            // completarse, el cambio de sesión recompone hacia Home/Admin — y hacia la
            // hoja de cambio obligatorio si el back marcó `mustChangePassword`.
            LoginScreen(viewModel = koinViewModel<LoginViewModel>())
        }

        Screen.ChangePassword -> {
            // El VM escribe el token nuevo y avisa que el cambio salió; el FLAG lo apaga
            // esta capa, y sólo después de derivar el vínculo (R3-001). Al revés, este
            // mismo `when` recompondría hacia el destino real con `bondRole` todavía en
            // null: un tercero montaría el Home de los progenitores.
            val changePasswordViewModel = koinViewModel<ChangePasswordViewModel>()
            DisposableEffect(Unit) {
                onDispose {
                    // S2: mientras el flag estaba encendido `GET /bonds` respondía 403, así
                    // que el login no pudo derivar el vínculo. Además del camino de éxito
                    // se pide al desmontarse la hoja —una red de seguridad para el caso en
                    // que el efecto de éxito no llegue a correr—; el coordinador comparte
                    // el guard entre los dos, así que una sola request queda en vuelo
                    // (R3-003) y ninguna se repite sobre un resultado ya concluyente.
                    bondDerivation.deriveOnDispose()
                }
            }
            ChangePasswordScreen(
                viewModel = changePasswordViewModel,
                onLogout = onLogout,
                onSuccess = { bondDerivation.deriveThenRelease() },
            )
        }

        Screen.Admin -> {
            val adminApi = koinInject<AdminApi>()
            val token = sessionManager.token
            if (token == null) {
                sessionManager.clear()
                return
            }
            val viewModel = remember(adminApi, token) {
                AdminViewModel(
                    adminApi = adminApi,
                    token = token,
                )
            }
            DisposableEffect(Unit) {
                onDispose { viewModel.destroy() }
            }
            AdminScreen(
                viewModel = viewModel,
                onLogout = onLogout,
            )
        }

        Screen.ThirdParty -> {
            val thirdPartyToken = sessionManager.token
            if (thirdPartyToken == null) {
                sessionManager.clear()
                return
            }
            ThirdPartyRoot(
                token = thirdPartyToken,
                userName = sessionManager.userName.orEmpty(),
                bondId = sessionManager.bondId,
                currentUserId = sessionManager.userId,
                onLogout = onLogout,
            )
        }

        Screen.Home -> {
            var bottomRoute by rememberSaveable { mutableStateOf("home") }
            var showNotifications by remember { mutableStateOf(false) }
            var expenseAttachmentDraft by remember { mutableStateOf<Pair<String, String>?>(null) }
            // Deep-link de notificaciones (slice 3): el tap en una notificación de
            // actividad deja el refEntityId acá, cambia a la pestaña de actividades
            // y ActividadesScreen lo consume abriendo el sheet de detalle.
            var pendingActivityDetailId by remember { mutableStateOf<String?>(null) }
            val token = sessionManager.token
            val userName = sessionManager.userName.orEmpty()

            if (token == null) {
                sessionManager.clear()
                return
            }

            // Terceros ya navega (T15): lista, alta, edición y revocación de los accesos
            // que este progenitor otorgó.
            val onNavigateBottom: (String) -> Unit = { route ->
                when (route) {
                    "home", "activities", "expenses", "thirdparty" -> bottomRoute = route
                    else -> Unit
                }
            }

            // Realtime (slice 5): UN manager por composición de Home, ya no dentro de la
            // pestaña Activities. El badge de Inicio necesita la señal
            // `notification.created` mientras el usuario está en Home, y la pestaña se
            // desmonta al navegar. Sin vínculo no hay frames posibles (el handshake
            // cerraría 4403 en bucle de reconexión), así que sólo corre con bondId.
            // Keyeado por httpClient a propósito: el token va en `tokenProvider`, que
            // relee la sesión en cada handshake, así que recrearlo con el token (T5
            // rota el access en vivo) sólo huérfanara el manager que los VM
            // retenidos de S3 guardan como dependencia.
            val bondId = sessionManager.bondId
            val currentUserId = sessionManager.userId
            val httpClient = koinInject<HttpClient>()
            val realtimeManager = remember(httpClient) {
                RealtimeConnectionManager(
                    http = httpClient,
                    url = Platform.wsUrl,
                    tokenProvider = { sessionManager.token },
                )
            }
            // Único dueño del ciclo de vida (antes lo era la rama Activities). start() y
            // stop() son idempotentes ⇒ exactamente UN stop() por manager, y un bondId que
            // aparece tarde (backfill) arranca el loop sin recrear el manager.
            DisposableEffect(realtimeManager, bondId) {
                if (bondId != null) realtimeManager.start() else realtimeManager.stop()
                onDispose { realtimeManager.stop() }
            }

            // ── S3 · Retención de pestañas ──────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────────
            // APIs de las tres pestañas: singletons de Koin, iguales durante toda la
            // sesión. Se resuelven acá porque las factories del holder son
            // @DisallowComposableCalls y no pueden llamar a `koinInject`.
            val activitiesApi = koinInject<ActivitiesApi>()
            val activitiesCategoriesApi = koinInject<CategoriesApi>()
            val activitiesBondsApi = koinInject<BondsApi>()
            val activitiesThirdPartiesApi = koinInject<ThirdPartiesApi>()
            val expensesApi = koinInject<ExpensesApi>()
            val expensesCategoriesApi = koinInject<CategoriesApi>()
            val thirdPartiesApi = koinInject<ThirdPartiesApi>()

            // El holder vive MIENTRAS VIVA la rama Home (a través de cambios de tab,
            // rotaciones y backfills): las reglas de identidad y destrucción son de
            // `RetainedTabViewModels`. Las factories capturan realtimeManager —estable
            // mientras viva Home— y reciben bondId/user/token frescos en cada creación.
            val tabViewModels = remember {
                RetainedTabViewModels(
                    createActivities = { bond, userId, t ->
                        ActividadesViewModel(
                            activitiesApi = activitiesApi,
                            categoriesApi = activitiesCategoriesApi,
                            bondsApi = activitiesBondsApi,
                            token = t,
                            bondId = bond,
                            currentUserId = userId,
                            realtime = realtimeManager,
                            thirdPartiesApi = activitiesThirdPartiesApi,
                        )
                    },
                    createExpenses = { bond, t ->
                        ExpensesViewModel(
                            api = expensesApi,
                            token = t,
                            bondId = bond,
                            categoriesApi = expensesCategoriesApi,
                            realtime = realtimeManager,
                        )
                    },
                    createThirdParties = { bond, t ->
                        ThirdPartiesViewModel(
                            api = thirdPartiesApi,
                            token = t,
                            bondId = bond,
                        )
                    },
                )
            }
            // Exactamente UN destroy() por VM: el efecto corre el dispose con el holder
            // que estaba vivo —la salida de Home (logout, cambio de rol, sesión vencida,
            // token==null) destruye los VM de ESA composición—. Un cambio de identidad
            // (backfill, re-derivación) destruye DENTRO del holder, en el primer
            // acquire con la identidad nueva; ocultar una pestaña NO destruye nada.
            DisposableEffect(tabViewModels) {
                onDispose { tabViewModels.destroyAll() }
            }
            // S3 · Los rememberSaveable de cada pestaña (scroll del riel, día marcado,
            // fila deslizada) sobreviven al cambio de tab: sin el provider, un branch
            // que sale de composición tira su estado aunque la rama vuelva después.
            val tabStateHolder = rememberSaveableStateHolder()

            // Notificaciones (slice 4): el contador vive acá porque lo leen DOS
            // superficies (la campana de Home y la lista) y lo escriben TRES
            // (el poller, markRead, markAllRead). Una sola fuente de verdad.
            val notificationsApi = koinInject<NotificationsApi>()
            val unreadBadge = remember(token) { UnreadBadge() }
            val unreadPoller = remember(token) {
                UnreadCountPoller(
                    api = notificationsApi,
                    token = token,
                    badge = unreadBadge,
                )
            }
            val unreadCount by unreadBadge.count.collectAsState()

            DisposableEffect(unreadPoller) {
                onDispose { unreadPoller.destroy() }
            }
            // Poll-only (S8): el bucle corre mientras haya una campana a la vista. Desde
            // S12 la campana vive también en Actividades (barra global), así que ya no
            // alcanza con "sólo Home": el contador tiene que estar fresco en las dos. En
            // la lista el VM ya sincroniza el badge, por eso ahí se detiene. Al volver de
            // la lista este efecto rearranca y fetcha de inmediato.
            LaunchedEffect(unreadPoller, showNotifications) {
                if (!showNotifications) {
                    unreadPoller.start()
                } else {
                    unreadPoller.stop()
                }
            }

            // Puente frame → badge (slice 5): un `notification.created` refresca el
            // contador sin esperar los 30 s del poll. El coalescer del manager ya acota
            // la ráfaga a ≤1 señal por ventana, así que esto son pocos GET extra, y
            // `refreshNow` funciona con el bucle parado (usuario en la lista o en
            // Actividades) ⇒ el badge no queda viejo mientras el poller duerme.
            LaunchedEffect(realtimeManager, unreadPoller) {
                realtimeManager.notificationSignals.collect {
                    unreadPoller.refreshNow()
                }
            }

            if (showNotifications) {
                // El VM se reconstruye en cada apertura ⇒ la lista siempre se carga
                // al abrirse, sin caché vieja entre visitas.
                val notificationsViewModel = remember(token) {
                    NotificationsViewModel(
                        api = notificationsApi,
                        token = token,
                        badge = unreadBadge,
                    )
                }
                DisposableEffect(notificationsViewModel) {
                    onDispose { notificationsViewModel.destroy() }
                }
                NotificationsScreen(
                    viewModel = notificationsViewModel,
                    onBack = { showNotifications = false },
                    // Deep-link (slice 3): el tap en una notificación cambia a actividades
                    // y deja el id pendiente para que la pantalla lo consuma.
                    onOpenActivity = { activityId ->
                        pendingActivityDetailId = activityId
                        showNotifications = false
                        bottomRoute = "activities"
                    },
                    onLogout = onLogout,
                )
            } else if (bottomRoute == "activities") {
                when {
                    bondId == null -> SinVinculoScreen(onGoHome = { bottomRoute = "home" })
                    else -> tabStateHolder.SaveableStateProvider("activities") {
                        // S3: el VM se crea la primera vez que la pestaña se muestra y se
                        // retiene después — cambiar de tab no lo destruye ni lo refetcha.
                        // La identidad (bondId/currentUserId, token fresco en cada creación)
                        // la administra `RetainedTabViewModels`; su destroy() corre al salir
                        // de Home o al cambiar la identidad, no al ocultar el tab.
                        // userId: login lo provee; sesiones legacy → backfill vía /auth/me.
                        // N4 (slice 5): el manager ya NO se detiene acá — su dueño es la
                        // pantalla Home, que sigue viva mientras el usuario navega.
                        val activitiesViewModel = tabViewModels.activities(
                            bondId = bondId,
                            currentUserId = currentUserId,
                            token = token,
                        )
                        ActividadesScreen(
                            viewModel = activitiesViewModel,
                            onNavigateBottom = onNavigateBottom,
                            onCreateExpenseFromAttachment = { _, attachmentId, fileName ->
                                expenseAttachmentDraft = attachmentId to fileName
                                bottomRoute = "expenses"
                            },
                            // S12 · la campana de la barra global abre la lista que ya
                            // vive en esta rama de Home; el contador es el mismo.
                            unreadCount = unreadCount,
                            onOpenNotifications = { showNotifications = true },
                            onLogout = onLogout,
                            pendingActivityDetailId = pendingActivityDetailId,
                            onPendingActivityDetailConsumed = { pendingActivityDetailId = null },
                        )
                    }
                }
            } else if (bottomRoute == "expenses") {
                when {
                    bondId == null -> SinVinculoScreen(onGoHome = { bottomRoute = "home" })
                    else -> tabStateHolder.SaveableStateProvider("expenses") {
                        // S3: retención — ver el comentario de la pestaña activities.
                        val expensesViewModel = tabViewModels.expenses(
                            bondId = bondId,
                            currentUserId = currentUserId,
                            token = token,
                        )
                        ExpensesScreen(
                            viewModel = expensesViewModel,
                            currentUserId = currentUserId,
                            onLogout = onLogout,
                            onNavigateBottom = onNavigateBottom,
                            unreadCount = unreadCount,
                            onOpenNotifications = { showNotifications = true },
                            pendingActivityAttachmentId = expenseAttachmentDraft?.first,
                            pendingActivityAttachmentFileName = expenseAttachmentDraft?.second,
                            onPendingAttachmentConsumed = { expenseAttachmentDraft = null },
                        )
                    }
                }
            } else if (bottomRoute == "thirdparty") {
                when {
                    bondId == null -> SinVinculoScreen(
                        onGoHome = { bottomRoute = "home" },
                        selectedRoute = "thirdparty",
                    )
                    else -> tabStateHolder.SaveableStateProvider("thirdparty") {
                        // S3: retención — ver el comentario de la pestaña activities.
                        val thirdPartiesViewModel = tabViewModels.thirdParties(
                            bondId = bondId,
                            currentUserId = currentUserId,
                            token = token,
                        )
                        // Comportamiento conservado: reentrar a la pestaña re-pide la lista
                        // (la única vía de frescura que tiene esta consola: el realtime NO
                        // la alimenta). Si el refetch por reentrada molesta, es un
                        // follow-up, no parte de S3.
                        LaunchedEffect(thirdPartiesViewModel) {
                            thirdPartiesViewModel.load()
                        }
                        ThirdPartiesScreen(
                            viewModel = thirdPartiesViewModel,
                            onLogout = onLogout,
                            onNavigateBottom = onNavigateBottom,
                            unreadCount = unreadCount,
                            onOpenNotifications = { showNotifications = true },
                        )
                    }
                }
            } else {
                HomeScreen(
                    viewModel = koinViewModel<HomeViewModel>(),
                    onLogout = onLogout,
                    onNavigateBottom = onNavigateBottom,
                    unreadCount = unreadCount,
                    onOpenNotifications = { showNotifications = true },
                    isDarkTheme = isDarkTheme,
                    onToggleTheme = onToggleTheme,
                )
            }
        }
    }
}

/**
 * Coordina la derivación del vínculo al salir del cambio obligatorio de contraseña (S2).
 *
 * Dos caminos la piden —el éxito del cambio y el desmontaje de la hoja— y este objeto es lo
 * que los vuelve un solo trabajo:
 *
 * - **Un intento en vuelo**: si ya hay una derivación corriendo, el segundo camino no
 *   arranca otra (R3-003).
 * - **Un presupuesto por token**: [BOND_DERIVATION_ATTEMPTS] intentos en total, compartidos
 *   entre los dos caminos. Agotado el presupuesto no se reintenta: el flag se apaga igual
 *   porque la contraseña YA cambió, y el routing cae en el Home de siempre.
 * - **Nada se repite sobre un resultado concluyente**: si la respuesta fue «hay rol» o «no
 *   hay vínculo/rol», [settledFor] lo recuerda y se deja de pedir. Ese es el caso que antes
 *   no terminaba nunca, porque `bondRole == null` no distingue «todavía no sé» de «no hay».
 * - **El flag lo apaga sólo el camino de éxito**, y recién cuando la derivación terminó
 *   (R3-001): [deriveOnDispose] deriva pero nunca libera el bloqueo.
 *
 * La derivación en sí vive en [deriveBondWithRetry] (token-free, APIs por Koin): este
 * coordinador es sólo el dueño del ciclo —scope, presupuesto y cuándo se libera el bloqueo.
 */
private class BondDerivationCoordinator(
    private val sessionManager: SessionManager,
    private val scope: CoroutineScope,
    private val bondsApi: BondsApi,
    private val thirdPartiesApi: ThirdPartiesApi,
) {
    /** Token cuya derivación ya quedó concluida: reintentar no cambiaría nada. */
    private var settledFor: String? = null

    /** Token al que pertenece el presupuesto de intentos ([attemptsUsed]). */
    private var budgetFor: String? = null
    private var attemptsUsed: Int = 0

    /** El único trabajo de derivación que puede estar corriendo. */
    private var inFlight: Job? = null

    /** Token cuyo éxito espera que se apague el flag cuando la derivación termine. */
    private var releaseRequestedFor: String? = null

    /**
     * Salida exitosa del cambio: deriva con el token NUEVO y DESPUÉS apaga el flag, que es
     * lo que hace recomponer el routing hacia la vista real.
     */
    fun deriveThenRelease() {
        val token = sessionManager.token ?: return
        releaseRequestedFor = token
        start()
    }

    /** Red de seguridad del desmontaje de la hoja: deriva, pero no apaga el flag. */
    fun deriveOnDispose() = start()

    private fun start() {
        val sessionToken = sessionManager.token
        if (sessionToken == null) {
            // Sin sesión no hay nada que derivar ni a quién liberar.
            releaseRequestedFor = null
            return
        }
        if (inFlight?.isActive == true) return
        if (settledFor == sessionToken) {
            releaseNow(sessionToken)
            return
        }

        val remaining = BOND_DERIVATION_ATTEMPTS - attemptsFor(sessionToken)
        val job = scope.launch {
            val settled = remaining > 0 && sessionManager.deriveBondWithRetry(
                bondsApi,
                thirdPartiesApi,
                remaining,
            )
            attemptsUsed += remaining.coerceAtLeast(0)
            if (sessionManager.token == sessionToken) {
                if (settled) {
                    settledFor = sessionToken
                } else {
                    // No se esconde: el rol queda en null y conviene poder verlo en el log. El
                    // flag se apaga igual — la contraseña cambió, y dejarlo encendido sería
                    // encerrar a la persona en la hoja por un fallo de red.
                    println(
                        "No se pudo derivar el vínculo tras el cambio de contraseña " +
                            "($BOND_DERIVATION_ATTEMPTS intentos); el bloqueo se apaga igual.",
                    )
                }
                releaseNow(sessionToken)
            } else {
                // La sesión cambió mientras corría: este trabajo es de OTRO usuario. No se
                // toca el flag de la sesión actual (R1/R3/R4-001) y no se reintenta contra
                // el token nuevo.
                if (releaseRequestedFor == sessionToken) releaseRequestedFor = null
            }
        }
        inFlight = job
        job.invokeOnCompletion {
            if (inFlight === job) inFlight = null
            // Una sesión nueva pudo pedir su liberación mientras el job viejo corría.
            if (releaseRequestedFor != null && releaseRequestedFor == sessionManager.token) {
                start()
            }
        }
    }

    /**
     * Apaga el bloqueo si el éxito de [sessionToken] lo pidió y esa sesión sigue viva.
     *
     * Keyeado por token a propósito: un pedido viejo de la sesión A no puede apagar el flag
     * de la sesión B que entró después (R1/R3/R4-001).
     */
    private fun releaseNow(sessionToken: String) {
        if (releaseRequestedFor != sessionToken) return
        releaseRequestedFor = null
        if (sessionManager.token != sessionToken) return
        sessionManager.updateMustChangePassword(false)
    }

    /** Intentos ya gastados para [sessionToken]; un token nuevo arranca el presupuesto. */
    private fun attemptsFor(sessionToken: String): Int {
        if (budgetFor != sessionToken) {
            budgetFor = sessionToken
            attemptsUsed = 0
        }
        return attemptsUsed
    }
}

/** Estado liviano sin VM (A14): sin vínculo activo no se puede listar actividades. */
@Composable
private fun SinVinculoScreen(
    onGoHome: () -> Unit,
    selectedRoute: String = "activities",
) {
    Scaffold(
        bottomBar = {
            BottomNavBar(
                selectedRoute = selectedRoute,
                onNavigate = { route -> if (route == "home") onGoHome() },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "Sin vínculo activo",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "No hay un vínculo activo para mostrar actividades.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(16.dp))
                Button(onClick = onGoHome) {
                    Text("Ir al inicio")
                }
            }
        }
    }
}
