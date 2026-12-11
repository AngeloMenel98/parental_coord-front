package com.parental.shared.feature.home.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.parental.shared.core.error.onFailure
import com.parental.shared.core.error.onSuccess
import com.parental.shared.feature.home.data.remote.HomeApi
import com.parental.shared.feature.home.domain.model.HomeSummary
import com.parental.shared.feature.session.data.SessionManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val isLoading: Boolean = true,
    /**
     * S4 · pull-to-refresh: es el estado que consume `PullToRefreshBox` — el idioma
     * de NotificationsScreen (S8). Con contenido ya cargado, un refresco NO vuelve
     * al skeleton: `isLoading` queda false y el spinner del pull es éste.
     */
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val summary: HomeSummary? = null,
    val userName: String = "",
    val complianceError: String? = null,
)

class HomeViewModel(
    private val homeApi: HomeApi,
    private val sessionManager: SessionManager,
) : ViewModel() {
    private val _uiState = MutableStateFlow(HomeUiState(userName = sessionManager.userName.orEmpty()))
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    /** Carga en curso: un nuevo "Reintentar" la cancela en vez de correr en paralelo. */
    private var loadJob: Job? = null

    init {
        loadHomeData()
    }

    fun loadHomeData() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, isRefreshing = false, error = null) }
            fetchHomeSummary()
        }
    }

    /**
     * S4 · pull-to-refresh, el mismo idioma de `NotificationsScreen`: re-pide EXACTAMENTE
     * el summary que carga [loadHomeData] (`GET` de resumen único; compliance viaja dentro).
     *
     * Guard anti-tormenta: mientras una carga está en vuelo, el pull NO dispara un segundo
     * fetch ni rearma recargas — el gesto se coalescea en la carga que ya corre.
     *
     * Con contenido ya en pantalla (idS8) el refresco no baja al skeleton: `isLoading`
     * queda false y el spinner es `isRefreshing`. Un fallo conserva lo cargado y va al
     * MISMO canal de error (`HomeUiState.error`) que la carga inicial.
     */
    fun refresh() {
        if (loadJob?.isActive == true) return
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoading = it.summary == null,
                    isRefreshing = it.summary != null,
                    error = null,
                )
            }
            fetchHomeSummary()
        }
    }

    /** El fetch compartido por [loadHomeData] y [refresh]: una sola copia de la regla. */
    private suspend fun fetchHomeSummary() {
        homeApi.getHomeSummary(currentUserId = sessionManager.userId)
            .onSuccess { summary ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        summary = summary,
                        // El compliance viaja DENTRO del summary (main): si el vínculo
                        // existe pero el cumplimiento no vino, es un fallo parcial y la
                        // tarjeta de cumplimiento muestra su propio error.
                        complianceError = if (summary.bondId != null && summary.compliance == null) {
                            "No se pudo cargar el cumplimiento"
                        } else {
                            null
                        },
                    )
                }
            }
            .onFailure { error ->
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        // El error es el RuntimeException del onFailure (HTTP <code>:
                        // <mensaje>); su message ya es apto para el usuario.
                        error = error.message?.ifBlank { null } ?: "No se pudo cargar el resumen",
                    )
                }
            }
    }
}
