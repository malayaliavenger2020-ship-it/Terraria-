package com.example.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.firestore.WorldRepository
import com.example.data.firestore.friendlyFirestoreMessage
import com.example.data.local.CachedWorldEntity
import com.example.data.local.PendingTransferEntity
import com.example.data.local.TransferDatabase
import com.example.data.model.Arm64Report
import com.example.data.model.CloudSyncStatus
import com.example.data.model.ConnectionState
import com.example.data.model.HostLock
import com.example.data.model.NetworkEndpoint
import com.example.data.model.ProbeResult
import com.example.data.model.SharedWorld
import com.example.data.model.TransferProgress
import com.example.data.model.TransportType
import com.example.data.model.UiState
import com.example.data.model.VersionStatus
import com.example.data.model.WorldMember
import com.example.data.model.WorldSize
import com.example.data.model.WorldVersion
import com.example.data.storage.FirestoreChunkStorageProvider
import com.example.data.storage.WorldChunkEngine
import com.example.diagnostics.Arm64FeasibilityProbe
import com.example.diagnostics.DeviceTelemetryCollector
import com.example.diagnostics.NetworkTransportProbe
import com.example.service.HostSessionService
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class WorldDashboardViewModel(
    private val appContext: Context,
    private val repository: WorldRepository
) : ViewModel() {

    private val transferDb = TransferDatabase.getInstance(appContext)
    private val transferDao = transferDb.transferDao()
    private val storageProvider = FirestoreChunkStorageProvider(
        context = appContext,
        db = repository.db,
        transferDao = transferDao
    )

    private val _selectedWorldId = MutableStateFlow<String?>(null)
    val selectedWorldId: StateFlow<String?> = _selectedWorldId.asStateFlow()

    val worldsState: StateFlow<UiState<List<SharedWorld>>> = repository.observeMyWorlds()
        .map<List<SharedWorld>, UiState<List<SharedWorld>>> { worlds ->
            if (_selectedWorldId.value == null && worlds.isNotEmpty()) {
                _selectedWorldId.value = worlds.first().id
            } else if (_selectedWorldId.value != null && worlds.none { it.id == _selectedWorldId.value }) {
                _selectedWorldId.value = worlds.firstOrNull()?.id
            }
            UiState.Success(worlds)
        }
        .catch { error ->
            val fsErr = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fsErr == null && error is CancellationException) throw error
            emit(UiState.Error(friendlyFirestoreMessage(fsErr ?: error, "Unable to load shared worlds")))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), UiState.Loading)

    val membersState: StateFlow<List<WorldMember>> = _selectedWorldId
        .flatMapLatest { worldId ->
            if (worldId.isNullOrBlank()) flowOf(emptyList())
            else repository.observeMembers(worldId).catch { error ->
                val fsErr = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
                emit(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val hostLockState: StateFlow<HostLock?> = _selectedWorldId
        .flatMapLatest { worldId ->
            if (worldId.isNullOrBlank()) flowOf(null)
            else repository.observeHostLock(worldId).catch { error ->
                val fsErr = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
                emit(null)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    private val _versionsPageLimit = MutableStateFlow(WorldRepository.VERSIONS_PAGE_SIZE)

    val versionsState: StateFlow<List<WorldVersion>> = kotlinx.coroutines.flow.combine(
        _selectedWorldId,
        _versionsPageLimit
    ) { worldId, limit -> worldId to limit }
        .flatMapLatest { (worldId, limit) ->
            if (worldId.isNullOrBlank()) flowOf(emptyList())
            else repository.observeVersions(worldId, limit).catch { error ->
                val fsErr = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fsErr == null && error is CancellationException) throw error
                emit(emptyList())
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), emptyList())

    val hasMoreVersions: StateFlow<Boolean> = kotlinx.coroutines.flow.combine(
        versionsState,
        _versionsPageLimit
    ) { list, limit -> list.size.toLong() >= limit }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), false)

    val pendingTransferState: StateFlow<PendingTransferEntity?> = _selectedWorldId
        .flatMapLatest { worldId ->
            if (worldId.isNullOrBlank()) flowOf(null)
            else transferDao.observePendingForWorld(worldId)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    val cachedWorldState: StateFlow<CachedWorldEntity?> = _selectedWorldId
        .flatMapLatest { worldId ->
            if (worldId.isNullOrBlank()) flowOf(null)
            else transferDao.observeCachedWorld(worldId)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), null)

    private val _transferProgress = MutableStateFlow(TransferProgress())
    val transferProgress: StateFlow<TransferProgress> = _transferProgress.asStateFlow()

    private val _cloudSyncStatus = MutableStateFlow(CloudSyncStatus.NO_WORLD_FILE)
    val cloudSyncStatus: StateFlow<CloudSyncStatus> = _cloudSyncStatus.asStateFlow()

    private val _arm64Report = MutableStateFlow(
        Arm64Report(
            telemetry = DeviceTelemetryCollector.collect(appContext),
            checks = emptyList(),
            scannedAtMs = 0L
        )
    )
    val arm64Report: StateFlow<Arm64Report> = _arm64Report.asStateFlow()

    private val _localEndpoints = MutableStateFlow<List<NetworkEndpoint>>(emptyList())
    val localEndpoints: StateFlow<List<NetworkEndpoint>> = _localEndpoints.asStateFlow()

    private val _manualEndpointHost = MutableStateFlow("")
    val manualEndpointHost: StateFlow<String> = _manualEndpointHost.asStateFlow()

    private val _manualEndpointPort = MutableStateFlow("7777")
    val manualEndpointPort: StateFlow<String> = _manualEndpointPort.asStateFlow()

    private val _selectedEndpointId = MutableStateFlow<String?>(null)
    val selectedEndpointId: StateFlow<String?> = _selectedEndpointId.asStateFlow()

    private val _probeResult = MutableStateFlow<ProbeResult?>(null)
    val probeResult: StateFlow<ProbeResult?> = _probeResult.asStateFlow()

    private val _isProbing = MutableStateFlow(false)
    val isProbing: StateFlow<Boolean> = _isProbing.asStateFlow()

    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _nowTickMs = MutableStateFlow(System.currentTimeMillis())
    val nowTickMs: StateFlow<Long> = _nowTickMs.asStateFlow()

    private val _idleCountdownSec = MutableStateFlow<Int?>(null)
    val idleCountdownSec: StateFlow<Int?> = _idleCountdownSec.asStateFlow()

    private val _showShutdownGate = MutableStateFlow(false)
    val showShutdownGate: StateFlow<Boolean> = _showShutdownGate.asStateFlow()

    private var clockJob: Job? = null
    private var syncedWorldMemberSnapshot: Map<String, List<String>> = emptyMap()

    init {
        startClockLoop()
        refreshDiagnostics()
        viewModelScope.launch {
            worldsState.collect { state ->
                if (state is UiState.Success) {
                    val current = state.data.firstOrNull { it.id == _selectedWorldId.value }
                    if (current != null) {
                        val prevMembers = syncedWorldMemberSnapshot[current.id]
                        if (prevMembers != current.memberUids) {
                            syncedWorldMemberSnapshot = syncedWorldMemberSnapshot + (current.id to current.memberUids)
                            // Only run full member sync when membership actually changes live;
                            // joinWorldByInvite already syncs once right after a new member joins.
                            if (prevMembers != null) {
                                repository.syncDenormalizedMemberUids(current)
                            }
                            val telemetry = DeviceTelemetryCollector.collect(appContext)
                            repository.updateMyPresence(current, telemetry, ConnectionState.ONLINE)
                        }
                        refreshSyncStatusLabel(current)
                    }
                }
            }
        }
        viewModelScope.launch {
            pendingTransferState.collect { pending ->
                if (pending != null && !_transferProgress.value.active) {
                    _cloudSyncStatus.value = CloudSyncStatus.INTERRUPTED
                }
            }
        }
    }

    private fun startClockLoop() {
        clockJob?.cancel()
        clockJob = viewModelScope.launch {
            while (isActive) {
                val now = System.currentTimeMillis()
                _nowTickMs.value = now
                updateIdleCountdownIfNeeded()
                delay(1000L)
            }
        }
    }

    private fun updateIdleCountdownIfNeeded() {
        val currentUid = Firebase.auth.currentUser?.uid ?: return
        val lock = hostLockState.value ?: return
        if (!lock.locked || lock.hostUid != currentUid) {
            _idleCountdownSec.value = null
            return
        }
        val otherPlayersOnline = membersState.value.any {
            it.uid != currentUid && (it.parsedState == ConnectionState.JOINED)
        }
        val countdown = _idleCountdownSec.value
        if (otherPlayersOnline) {
            _idleCountdownSec.value = null
        } else if (countdown != null && countdown > 0) {
            _idleCountdownSec.value = countdown - 1
            if (countdown - 1 == 0) {
                _showShutdownGate.value = true
                _idleCountdownSec.value = null
            }
        }
    }

    private fun refreshSyncStatusLabel(world: SharedWorld) {
        if (_transferProgress.value.active) return
        _cloudSyncStatus.value = when {
            pendingTransferState.value != null -> CloudSyncStatus.INTERRUPTED
            world.activeVersionId.isNullOrBlank() -> CloudSyncStatus.NO_WORLD_FILE
            else -> CloudSyncStatus.SYNCED
        }
    }

    fun selectWorld(worldId: String) {
        if (_selectedWorldId.value != worldId) {
            _versionsPageLimit.value = WorldRepository.VERSIONS_PAGE_SIZE
        }
        _selectedWorldId.value = worldId
    }

    fun loadMoreVersions() {
        _versionsPageLimit.value = (_versionsPageLimit.value + WorldRepository.VERSIONS_PAGE_SIZE).coerceAtMost(100L)
    }

    fun clearBanner() {
        _bannerMessage.value = null
    }

    fun dismissShutdownGate() {
        _showShutdownGate.value = false
    }

    fun openShutdownGate() {
        _showShutdownGate.value = true
    }

    fun updateManualEndpoint(host: String, port: String) {
        _manualEndpointHost.value = host
        _manualEndpointPort.value = port
    }

    fun selectLocalEndpoint(endpointId: String) {
        _selectedEndpointId.value = endpointId
        val lock = hostLockState.value
        val uid = Firebase.auth.currentUser?.uid
        val world = currentWorld()
        if (lock != null && lock.locked && lock.hostUid == uid && world != null) {
            val ep = _localEndpoints.value.firstOrNull { it.id == endpointId } ?: return
            HostSessionService.updateEndpoint(appContext, ep.address, ep.port, ep.transportType)
            viewModelScope.launch {
                repository.renewHostHeartbeat(
                    worldId = world.id,
                    endpointHost = ep.address,
                    endpointPort = ep.port,
                    transportType = ep.transportType,
                    connectedPlayerUids = lock.connectedPlayerUids
                )
            }
        }
    }

    fun refreshDiagnostics() {
        viewModelScope.launch(Dispatchers.IO) {
            val report = Arm64FeasibilityProbe.run(appContext)
            val endpoints = NetworkTransportProbe.discoverLocalEndpoints(appContext)
            _arm64Report.value = report
            _localEndpoints.value = endpoints
            if (_selectedEndpointId.value == null) {
                _selectedEndpointId.value = endpoints.firstOrNull()?.id
            }
        }
    }

    fun currentWorld(): SharedWorld? {
        val state = worldsState.value
        return if (state is UiState.Success) {
            state.data.firstOrNull { it.id == _selectedWorldId.value }
        } else null
    }

    private fun chosenHostEndpoint(): Triple<String, Int, TransportType> {
        val manualIp = _manualEndpointHost.value.trim()
        val manualPort = _manualEndpointPort.value.trim().toIntOrNull()?.coerceIn(1, 65535) ?: 7777
        if (manualIp.isNotBlank()) {
            return Triple(manualIp, manualPort, TransportType.MANUAL)
        }
        val endpoints = _localEndpoints.value
        val picked = endpoints.firstOrNull { it.id == _selectedEndpointId.value } ?: endpoints.firstOrNull()
        return if (picked != null) {
            Triple(picked.address, picked.port, picked.transportType)
        } else {
            Triple("", 7777, TransportType.NONE)
        }
    }

    fun createWorld(name: String, size: WorldSize, terrariaVersion: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val telemetry = DeviceTelemetryCollector.collect(appContext)
            val result = repository.createWorld(name, size, terrariaVersion, telemetry)
            _isBusy.value = false
            result.onSuccess { created ->
                _selectedWorldId.value = created.id
                _bannerMessage.value = "Created '${created.name}' • Invite Code: ${created.inviteCode}"
            }.onFailure { err ->
                _bannerMessage.value = friendlyFirestoreMessage(err, "Failed to create world")
            }
        }
    }

    fun joinWorld(inviteCode: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val telemetry = DeviceTelemetryCollector.collect(appContext)
            val result = repository.joinWorldByInvite(inviteCode, telemetry)
            _isBusy.value = false
            result.onSuccess { worldId ->
                _selectedWorldId.value = worldId
                _bannerMessage.value = "Joined shared world successfully."
            }.onFailure { err ->
                _bannerMessage.value = friendlyFirestoreMessage(err, "Failed to join world")
            }
        }
    }

    fun importWorldFile(uri: Uri, notes: String = "Imported via SAF", releaseLockAfter: Boolean = false) {
        val world = currentWorld() ?: return
        viewModelScope.launch {
            _isBusy.value = true
            _cloudSyncStatus.value = CloudSyncStatus.UPLOADING
            val readResult = withContext(Dispatchers.IO) {
                try {
                    val bytes = appContext.contentResolver.openInputStream(uri)?.use { input ->
                        val maxBytes = WorldChunkEngine.MAX_RAW_WORLD_BYTES
                        val buf = ByteArray(16_384)
                        val out = java.io.ByteArrayOutputStream()
                        var total = 0L
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            total += read
                            require(total <= maxBytes) {
                                "Selected file exceeds the 100 MB cloud backup limit."
                            }
                            out.write(buf, 0, read)
                        }
                        out.toByteArray()
                    } ?: error("Could not open selected file.")
                    val header = WorldChunkEngine.inspectTerrariaHeader(bytes)
                    Result.success(bytes to header)
                } catch (_: OutOfMemoryError) {
                    Result.failure(IllegalStateException("Not enough free RAM to load this world file. Close other apps and try again."))
                } catch (e: Exception) {
                    Result.failure(e)
                }
            }
            readResult.onSuccess { (bytes, header) ->
                val telemetry = DeviceTelemetryCollector.collect(appContext)
                val token = hostLockState.value?.fencingToken ?: 0L
                val uploadRes = storageProvider.uploadWorldBytes(
                    world = world,
                    rawBytes = bytes,
                    deviceModel = telemetry.displayDeviceName,
                    fencingToken = token,
                    notes = "$notes (${header.summary})".take(200),
                    onProgress = { _transferProgress.value = it }
                )
                _transferProgress.value = TransferProgress()
                uploadRes.onSuccess { ver ->
                    _cloudSyncStatus.value = CloudSyncStatus.SYNCED
                    _bannerMessage.value = "Uploaded v${ver.versionNumber} (${WorldChunkEngine.formatBytes(ver.rawSizeBytes)}) • SHA-256 ${WorldChunkEngine.shortHash(ver.rawSha256)}"
                    if (releaseLockAfter) {
                        finishStopAndRelease(world)
                    }
                    // Auto-prune if above retention limit
                    autoPruneIfNeeded(world.copy(activeVersionId = ver.id, activeVersionNumber = ver.versionNumber))
                }.onFailure { err ->
                    _cloudSyncStatus.value = CloudSyncStatus.INTERRUPTED
                    _bannerMessage.value = "Upload interrupted: ${friendlyFirestoreMessage(err)}. Tap Resume Upload to continue."
                }
            }.onFailure { err ->
                _cloudSyncStatus.value = CloudSyncStatus.ERROR
                _bannerMessage.value = err.message ?: "Unable to read .wld file."
            }
            _isBusy.value = false
        }
    }

    fun resumePendingUpload() {
        val world = currentWorld() ?: return
        val pending = pendingTransferState.value ?: return
        viewModelScope.launch {
            _isBusy.value = true
            _cloudSyncStatus.value = CloudSyncStatus.UPLOADING
            val telemetry = DeviceTelemetryCollector.collect(appContext)
            val result = storageProvider.resumePendingUpload(
                world = world,
                pending = pending,
                deviceModel = telemetry.displayDeviceName,
                onProgress = { _transferProgress.value = it }
            )
            _transferProgress.value = TransferProgress()
            _isBusy.value = false
            result.onSuccess { ver ->
                _cloudSyncStatus.value = CloudSyncStatus.SYNCED
                _bannerMessage.value = "Resumed & committed v${ver.versionNumber} (${WorldChunkEngine.shortHash(ver.rawSha256)})"
            }.onFailure { err ->
                _cloudSyncStatus.value = CloudSyncStatus.INTERRUPTED
                _bannerMessage.value = "Resume failed: ${friendlyFirestoreMessage(err)}"
            }
        }
    }

    fun startHosting() {
        val world = currentWorld() ?: run {
            _bannerMessage.value = "Create or join a shared world first."
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            val (report, endpoints) = withContext(Dispatchers.IO) {
                Arm64FeasibilityProbe.run(appContext) to NetworkTransportProbe.discoverLocalEndpoints(appContext)
            }
            _arm64Report.value = report
            _localEndpoints.value = endpoints
            if (_selectedEndpointId.value == null) {
                _selectedEndpointId.value = endpoints.firstOrNull()?.id
            }
            val telemetry = report.telemetry
            val (hostIp, hostPort, transport) = chosenHostEndpoint()

            // Unrestricted hosting on every Android device
            val lockRes = repository.acquireHostLock(
                world = world,
                deviceModel = telemetry.displayDeviceName,
                endpointHost = hostIp,
                endpointPort = hostPort,
                transportType = transport
            )

            lockRes.onFailure { err ->
                _isBusy.value = false
                _bannerMessage.value = friendlyFirestoreMessage(err, "Could not acquire host lock.")
                return@launch
            }

            val acquiredLock = lockRes.getOrThrow()

            // Automatically download & verify latest authoritative world if available
            val activeVerId = world.activeVersionId
            if (!activeVerId.isNullOrBlank()) {
                val ver = versionsState.value.firstOrNull { it.id == activeVerId }
                    ?: repository.getVersion(world.id, activeVerId).getOrNull()
                if (ver != null) {
                    _cloudSyncStatus.value = CloudSyncStatus.DOWNLOADING
                    val dlRes = storageProvider.downloadAndVerifyVersion(
                        world = world,
                        version = ver,
                        onProgress = { _transferProgress.value = it }
                    )
                    _transferProgress.value = TransferProgress()
                    if (dlRes.isFailure) {
                        _cloudSyncStatus.value = CloudSyncStatus.ERROR
                        repository.releaseHostLock(world.id)
                        _isBusy.value = false
                        _bannerMessage.value = "Download failed; lock safely released: ${dlRes.exceptionOrNull()?.message}"
                        return@launch
                    }
                    _cloudSyncStatus.value = CloudSyncStatus.SYNCED
                }
            }

            repository.updateMyPresence(world, telemetry, ConnectionState.HOSTING)
            HostSessionService.start(
                context = appContext,
                worldId = world.id,
                worldName = world.name,
                endpointHost = hostIp,
                endpointPort = hostPort,
                transportType = transport
            )
            _idleCountdownSec.value = world.idleTimeoutSeconds.toInt()
            _isBusy.value = false
            _bannerMessage.value = "Host lock #${acquiredLock.fencingToken} acquired on ${telemetry.displayDeviceName}. " +
                "Note: Android cannot run x86_64 Terraria server inside an APK — use ARM64 Lab to verify your runtime."
        }
    }

    fun releaseHostWithoutUpload() {
        val world = currentWorld() ?: return
        viewModelScope.launch {
            _isBusy.value = true
            _showShutdownGate.value = false
            finishStopAndRelease(world)
            _isBusy.value = false
        }
    }

    fun forceReleaseExpiredLock() {
        val world = currentWorld() ?: return
        viewModelScope.launch {
            _isBusy.value = true
            repository.releaseHostLock(world.id).onSuccess {
                _bannerMessage.value = "Expired host lease cleared. You can now safely take over hosting."
            }.onFailure { err ->
                _bannerMessage.value = friendlyFirestoreMessage(err, "Unable to clear lock.")
            }
            _isBusy.value = false
        }
    }

    private suspend fun finishStopAndRelease(world: SharedWorld) {
        HostSessionService.stop(appContext)
        _idleCountdownSec.value = null
        val telemetry = DeviceTelemetryCollector.collect(appContext)
        repository.updateMyPresence(world, telemetry, ConnectionState.ONLINE)
        repository.releaseHostLock(world.id).onSuccess {
            _bannerMessage.value = "Host lock released cleanly."
        }.onFailure { err ->
            _bannerMessage.value = friendlyFirestoreMessage(err, "Lock release warning")
        }
    }

    fun probeHostEndpoint(host: String, port: Int) {
        viewModelScope.launch {
            _isProbing.value = true
            val res = NetworkTransportProbe.probeTcpEndpoint(host, port)
            _probeResult.value = res
            _isProbing.value = false
            _bannerMessage.value = res.message
        }
    }

    fun exportVersionToUri(version: WorldVersion, destUri: Uri) {
        val world = currentWorld() ?: return
        viewModelScope.launch {
            _isBusy.value = true
            _cloudSyncStatus.value = CloudSyncStatus.DOWNLOADING
            val dl = storageProvider.downloadAndVerifyVersion(
                world = world,
                version = version,
                onProgress = { _transferProgress.value = it }
            )
            _transferProgress.value = TransferProgress()
            dl.onSuccess { localFile ->
                val writeRes = withContext(Dispatchers.IO) {
                    try {
                        appContext.contentResolver.openOutputStream(destUri)?.use { out ->
                            localFile.inputStream().use { it.copyTo(out) }
                        } ?: error("Cannot open destination URI.")
                        Result.success(Unit)
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                }
                _cloudSyncStatus.value = CloudSyncStatus.SYNCED
                writeRes.onSuccess {
                    _bannerMessage.value = "Exported v${version.versionNumber} (${WorldChunkEngine.formatBytes(version.rawSizeBytes)}) verified by SHA-256."
                }.onFailure { err ->
                    _bannerMessage.value = "Export failed: ${err.message}"
                }
            }.onFailure { err ->
                _cloudSyncStatus.value = CloudSyncStatus.ERROR
                _bannerMessage.value = "Download/verification failed: ${friendlyFirestoreMessage(err)}"
            }
            _isBusy.value = false
        }
    }

    fun restoreVersion(version: WorldVersion) {
        val world = currentWorld() ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val telemetry = DeviceTelemetryCollector.collect(appContext)
            repository.restoreVersionPointer(world, version, telemetry.displayDeviceName)
                .onSuccess {
                    _bannerMessage.value = "Authoritative world rolled back to v${version.versionNumber}."
                }
                .onFailure { err ->
                    _bannerMessage.value = friendlyFirestoreMessage(err, "Restore failed.")
                }
            _isBusy.value = false
        }
    }

    fun pruneOldBackups() {
        val world = currentWorld() ?: return
        viewModelScope.launch {
            _isBusy.value = true
            storageProvider.pruneOldVersions(
                world = world,
                versions = versionsState.value,
                keepCount = world.retentionLimit.toInt()
            ).onSuccess { count ->
                _bannerMessage.value = if (count == 0) {
                    "All backups are within your retention limit (${world.retentionLimit})."
                } else {
                    "Pruned $count old backup version(s)."
                }
            }.onFailure { err ->
                _bannerMessage.value = friendlyFirestoreMessage(err, "Backup prune failed.")
            }
            _isBusy.value = false
        }
    }

    fun updateWorldSettings(retentionLimit: Long, idleTimeoutSeconds: Long, size: WorldSize) {
        val world = currentWorld() ?: return
        viewModelScope.launch {
            repository.updateWorldSettings(world, retentionLimit, idleTimeoutSeconds, size)
                .onSuccess {
                    _bannerMessage.value = "Saved world settings (keep $retentionLimit backups, ${idleTimeoutSeconds}s idle timer)."
                }
                .onFailure { err ->
                    _bannerMessage.value = friendlyFirestoreMessage(err, "Could not update settings.")
                }
        }
    }

    private suspend fun autoPruneIfNeeded(world: SharedWorld) {
        val uid = Firebase.auth.currentUser?.uid ?: return
        val committed = versionsState.value.filter { it.parsedStatus == VersionStatus.COMMITTED }
        if (committed.size > world.retentionLimit.toInt()) {
            val hasPrunable = committed
                .filter { it.id != world.activeVersionId }
                .drop((world.retentionLimit.toInt() - 1).coerceAtLeast(0))
                .any { world.ownerUid == uid || it.uploadedByUid == uid }
            if (hasPrunable) {
                storageProvider.pruneOldVersions(world, versionsState.value, world.retentionLimit.toInt())
            }
        }
    }

    suspend fun prepareSignOutCleanup() {
        val world = currentWorld()
        val lock = hostLockState.value
        val uid = Firebase.auth.currentUser?.uid
        HostSessionService.stop(appContext)
        if (world != null && uid != null) {
            if (lock != null && lock.locked && lock.hostUid == uid) {
                repository.releaseHostLock(world.id)
            }
            val telemetry = DeviceTelemetryCollector.collect(appContext)
            repository.updateMyPresence(world, telemetry, ConnectionState.OFFLINE)
        }
    }

    override fun onCleared() {
        clockJob?.cancel()
        super.onCleared()
    }

    fun formatRelativeTime(timestampMs: Long?): String {
        if (timestampMs == null || timestampMs <= 0L) return "Never"
        val deltaSec = ((_nowTickMs.value - timestampMs) / 1000L).coerceAtLeast(0L)
        return when {
            deltaSec < 10L -> "Just now"
            deltaSec < 60L -> "${deltaSec}s ago"
            deltaSec < 3600L -> "${deltaSec / 60L}m ago"
            deltaSec < 86400L -> "${deltaSec / 3600L}h ago"
            else -> "${deltaSec / 86400L}d ago"
        }
    }
}
