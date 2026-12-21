package com.fibernet.monitor.ui.screens.dashboard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fibernet.monitor.data.model.BaseInfoResponse
import com.fibernet.monitor.data.model.DeviceItem
import com.fibernet.monitor.data.repository.CombinedRouterStatus
import com.fibernet.monitor.data.repository.RouterRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.min

enum class DeviceFilterTab {
    ALL, BAND_24G, BAND_5G, LAN
}

data class DashboardUiState(
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val devices: List<DeviceItem> = emptyList(),
    val routerStatus: CombinedRouterStatus = CombinedRouterStatus(),
    val selectedFilter: DeviceFilterTab = DeviceFilterTab.ALL,
    val searchQuery: String = "",
    val errorMessage: String? = null,
    val successMessage: String? = null,
    val deviceToBlock: DeviceItem? = null,
    val isActionInProgress: Boolean = false,
    // Real PON traffic, computed from the ponBytes counter delta.
    // History starts empty and only ever holds measured points (KB/s).
    val downSpeedKBps: Long = 0,
    val upSpeedKBps: Long = 0,
    val downloadSpeedHistory: List<Float> = emptyList(),
    val uploadSpeedHistory: List<Float> = emptyList(),
    val lastUpdatedMs: Long = 0L,
    val routerIp: String = ""
) {
    val filteredDevices: List<DeviceItem>
        get() = devices.filter { dev ->
            val matchTab = when (selectedFilter) {
                DeviceFilterTab.ALL -> true
                DeviceFilterTab.BAND_24G -> dev.accessType.contains("2.4", ignoreCase = true)
                DeviceFilterTab.BAND_5G -> dev.accessType.contains("5G", ignoreCase = true)
                DeviceFilterTab.LAN -> dev.accessType.contains("LAN", ignoreCase = true) || dev.rssi == 0
            }
            val matchSearch = if (searchQuery.isBlank()) true else {
                dev.hostName.contains(searchQuery, ignoreCase = true) ||
                dev.ipAddress.contains(searchQuery, ignoreCase = true) ||
                dev.macAddress.contains(searchQuery, ignoreCase = true)
            }
            matchTab && matchSearch
        }
}

/**
 * Tiered polling, based on live measurements against the user's
 * FiberHome HG6045F3 (2026-12-22): the router has no push channel,
 * every value comes from a GET /cgi-bin/ajax poll, exactly like its
 * own web interface (XHR.get in mainLeft.js).
 *
 * - Fast tier: get_base_info only (225-542 ms measured). Carries
 *   CPU/RAM/optics and the PON byte counters, so live speed is the
 *   counter delta over elapsed time, not a sum of per-device speeds.
 * - Medium tier: get_lan_status (device list).
 * - Slow tier: full status (WAN/home/device info rarely changes).
 *
 * The user's refresh-interval setting scales the medium tier
 * (5s/10s/30s, 0 = manual only); fast/slow derive from it.
 * Polling pauses while the dashboard is not visible and backs off
 * on failure, keeping the last real data instead of inventing any.
 */
class DashboardViewModel(
    private val repository: RouterRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(DashboardUiState())
    val uiState: StateFlow<DashboardUiState> = _uiState.asStateFlow()

    private var settingsJob: Job? = null
    private var fastJob: Job? = null
    private var devicesJob: Job? = null
    private var slowJob: Job? = null

    @Volatile
    private var pollingActive: Boolean = true
    private var intervalSeconds: Int = 10
    private var fullLoadInFlight: Boolean = false

    // PON counter baseline for the speed delta.
    private var lastPonReceived: Long = -1L
    private var lastPonSent: Long = -1L
    private var lastPonAtMs: Long = 0L

    init {
        loadData(isInitial = true)
        settingsJob = viewModelScope.launch {
            repository.settingsFlow.collect { settings ->
                _uiState.update { it.copy(routerIp = settings.routerIp) }
                if (settings.refreshIntervalSeconds != intervalSeconds) {
                    intervalSeconds = settings.refreshIntervalSeconds
                    restartPolling()
                }
            }
        }
        restartPolling()
    }

    /** Called by the screen lifecycle: pause off-screen / screen-off. */
    fun setPollingActive(active: Boolean) {
        if (pollingActive == active) return
        pollingActive = active
        if (active) {
            restartPolling()
            viewModelScope.launch { fetchFastTier() }
        } else {
            stopPolling()
        }
    }

    private fun stopPolling() {
        fastJob?.cancel(); fastJob = null
        devicesJob?.cancel(); devicesJob = null
        slowJob?.cancel(); slowJob = null
    }

    private fun restartPolling() {
        stopPolling()
        if (!pollingActive || intervalSeconds <= 0) return

        val devicesMs = (intervalSeconds * 1000L).coerceAtLeast(5_000L)
        val fastMs = if (intervalSeconds <= 10) 2_000L else 5_000L
        val slowMs = devicesMs * 6

        fastJob = viewModelScope.launch {
            var failures = 0
            while (isActive) {
                val ok = fetchFastTier()
                failures = if (ok) 0 else failures + 1
                // Back off on failure (2s -> 4s -> 8s ... capped 30s),
                // keeping the last real values on screen meanwhile.
                val wait = if (failures == 0) fastMs
                    else min(30_000L, fastMs shl min(failures, 4))
                delay(wait)
            }
        }
        devicesJob = viewModelScope.launch {
            while (isActive) {
                delay(devicesMs)
                fetchDevices()
            }
        }
        slowJob = viewModelScope.launch {
            while (isActive) {
                delay(slowMs)
                fetchSlowTier()
            }
        }
    }

    private fun recordPonBaseline(base: BaseInfoResponse, atMs: Long) {
        lastPonReceived = base.ponBytesReceived.toLongOrNull() ?: -1L
        lastPonSent = base.ponBytesSent.toLongOrNull() ?: -1L
        lastPonAtMs = atMs
    }

    /** One fast-tier poll. Returns false on failure (for backoff). */
    private suspend fun fetchFastTier(): Boolean {
        val res = repository.getBaseInfoFresh()
        val base = res.getOrNull() ?: return false
        val now = System.currentTimeMillis()
        val received = base.ponBytesReceived.toLongOrNull() ?: -1L
        val sent = base.ponBytesSent.toLongOrNull() ?: -1L

        var downKBps: Long? = null
        var upKBps: Long? = null
        if (lastPonReceived >= 0 && received >= lastPonReceived &&
            lastPonSent >= 0 && sent >= lastPonSent && now > lastPonAtMs
        ) {
            val elapsedSec = (now - lastPonAtMs) / 1000.0
            downKBps = ((received - lastPonReceived) / 1024.0 / elapsedSec).toLong()
            upKBps = ((sent - lastPonSent) / 1024.0 / elapsedSec).toLong()
        }
        // Counter reset (router reboot) or first sample: re-baseline
        // without emitting a fabricated point.
        recordPonBaseline(base, now)

        _uiState.update { state ->
            state.copy(
                routerStatus = state.routerStatus.copy(baseInfo = base, isConnected = true),
                downSpeedKBps = downKBps ?: state.downSpeedKBps,
                upSpeedKBps = upKBps ?: state.upSpeedKBps,
                downloadSpeedHistory = if (downKBps != null) {
                    (state.downloadSpeedHistory + downKBps.toFloat()).takeLast(30)
                } else state.downloadSpeedHistory,
                uploadSpeedHistory = if (upKBps != null) {
                    (state.uploadSpeedHistory + upKBps.toFloat()).takeLast(30)
                } else state.uploadSpeedHistory,
                lastUpdatedMs = now
            )
        }
        return true
    }

    private suspend fun fetchDevices() {
        val res = repository.getConnectedDevices(force = true)
        res.getOrNull()?.let { devices ->
            _uiState.update { it.copy(devices = devices) }
        }
    }

    private suspend fun fetchSlowTier() {
        val res = repository.getRouterStatus(force = true)
        val status = res.getOrNull() ?: return
        if (!status.isConnected) return
        val now = System.currentTimeMillis()
        recordPonBaseline(status.baseInfo, now)
        _uiState.update { it.copy(routerStatus = status, lastUpdatedMs = now) }
    }

    fun loadData(isInitial: Boolean = false) {
        if (fullLoadInFlight) return
        fullLoadInFlight = true
        viewModelScope.launch {
            try {
                if (isInitial) _uiState.update { it.copy(isLoading = true, errorMessage = null) }
                else _uiState.update { it.copy(isRefreshing = true) }

                val statusDeferred = async { repository.getRouterStatus(force = true) }
                val devicesDeferred = async { repository.getConnectedDevices(force = true) }
                val statusRes = statusDeferred.await()
                val devicesRes = devicesDeferred.await()
                val now = System.currentTimeMillis()

                val status = statusRes.getOrNull()
                if (status != null && status.isConnected) {
                    recordPonBaseline(status.baseInfo, now)
                }
                _uiState.update { state ->
                    state.copy(
                        isLoading = false,
                        isRefreshing = false,
                        routerStatus = status ?: state.routerStatus,
                        devices = devicesRes.getOrDefault(state.devices),
                        lastUpdatedMs = if (status?.isConnected == true) now else state.lastUpdatedMs,
                        errorMessage = if (devicesRes.isFailure) {
                            devicesRes.exceptionOrNull()?.message
                        } else null
                    )
                }
            } finally {
                fullLoadInFlight = false
            }
        }
    }

    fun setFilterTab(tab: DeviceFilterTab) {
        _uiState.update { it.copy(selectedFilter = tab) }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun showBlockConfirmation(device: DeviceItem) {
        _uiState.update { it.copy(deviceToBlock = device) }
    }

    fun dismissBlockConfirmation() {
        _uiState.update { it.copy(deviceToBlock = null) }
    }

    fun confirmBlockDevice() {
        val target = _uiState.value.deviceToBlock ?: return
        val mac = target.macAddress.trim()
        if (mac.isBlank()) {
            _uiState.update { it.copy(deviceToBlock = null, errorMessage = "Cannot block device: MAC address is unavailable.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isActionInProgress = true, deviceToBlock = null) }
            val res = repository.blockDevice(mac)
            if (res.isSuccess) {
                _uiState.update {
                    it.copy(
                        isActionInProgress = false,
                        successMessage = "Device '${target.displayName}' ($mac) blocked successfully."
                    )
                }
                loadData(isInitial = false)
            } else {
                _uiState.update {
                    it.copy(
                        isActionInProgress = false,
                        errorMessage = "Failed to block device: ${res.exceptionOrNull()?.message}"
                    )
                }
            }
        }
    }

    fun clearMessages() {
        _uiState.update { it.copy(errorMessage = null, successMessage = null) }
    }
}
