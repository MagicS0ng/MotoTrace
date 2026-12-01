package com.mototrace.app.ui

import android.app.Application
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.imageLoader
import coil.memory.MemoryCache
import com.mototrace.app.MotoTraceApp
import com.mototrace.app.R
import com.mototrace.app.data.MapTileConfig
import com.mototrace.app.data.MediaStorePhotoScanner
import com.mototrace.app.data.RideExporter
import com.mototrace.app.data.db.AppDatabase
import com.mototrace.app.data.db.RideEntity
import com.mototrace.app.data.db.RideMusicSegmentEntity
import com.mototrace.app.data.db.RidePhotoEntity
import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.domain.MediaPresenceState
import com.mototrace.app.service.PassiveTrackingService
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

@OptIn(FlowPreview::class)
class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val dao = AppDatabase.get(app).dao()
    private val mapStore = (app as MotoTraceApp).mapConfigStore
    private val photoSyncMutex = Mutex()
    private val errorProbeCooldownMs = ConcurrentHashMap<Long, Long>()

    private val reconcileSignal = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    private val mediaObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            reconcileSignal.tryEmit(Unit)
        }
    }

    val runtimeState = PassiveTrackingService.runtimeState
    val tileConfig = mapStore.config

    private val _selectedRideId = MutableStateFlow<Long?>(null) // null = 全部摩旅版图
    val selectedRideId: StateFlow<Long?> = _selectedRideId.asStateFlow()

    val rides: StateFlow<List<RideEntity>> = dao.observeAllRides()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allTrackPoints: StateFlow<List<TrackPointEntity>> = dao.observeAllTrackPoints()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allPhotos: StateFlow<List<RidePhotoEntity>> = dao.observeAllPhotos()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allMusicSegments: StateFlow<List<RideMusicSegmentEntity>> = dao.observeAllMusicSegments()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _toastMessage = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toastMessage: SharedFlow<String> = _toastMessage.asSharedFlow()

    init {
        viewModelScope.launch {
            MediaStorePhotoScanner.prunedUrisFlow.collect { uris ->
                evictMapPhotoThumbnails(uris)
                val memCache = getApplication<Application>().imageLoader.memoryCache
                if (memCache != null) {
                    uris.forEach { uri -> memCache.remove(MemoryCache.Key(uri)) }
                }
            }
        }

        viewModelScope.launch {
            reconcileSignal
                .debounce(320L)
                .collect {
                    val context = getApplication<Application>()
                    photoSyncMutex.withLock {
                        MediaStorePhotoScanner.reconcileAllIndexedPhotos(context, dao)
                    }
                }
        }

        runCatching {
            app.contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                mediaObserver
            )
        }

        reconcilePhotosWithGallery()
    }

    override fun onCleared() {
        runCatching {
            getApplication<Application>().contentResolver.unregisterContentObserver(mediaObserver)
        }
        super.onCleared()
    }

    fun selectRide(rideId: Long?) {
        _selectedRideId.value = rideId
    }

    fun updateMapConfig(config: MapTileConfig) {
        mapStore.update(config)
    }

    fun reconcilePhotosWithGallery() {
        errorProbeCooldownMs.clear()
        reconcileSignal.tryEmit(Unit)
    }

    fun onPhotoLoadError(photo: RidePhotoEntity) {
        val now = System.currentTimeMillis()
        val prev = errorProbeCooldownMs[photo.mediaStoreId]
        if (prev != null && (now - prev) < 15_000L) return
        errorProbeCooldownMs[photo.mediaStoreId] = now

        viewModelScope.launch {
            val app = getApplication<Application>()
            val state = photoSyncMutex.withLock {
                MediaStorePhotoScanner.verifyAndPrunePhotoOnReadError(app, dao, photo)
            }
            if (state == MediaPresenceState.DELETED_OR_TRASHED) {
                errorProbeCooldownMs.remove(photo.mediaStoreId)
            }
        }
    }

    fun rescanPhotosForRide(rideId: Long) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val count = photoSyncMutex.withLock {
                MediaStorePhotoScanner.scanAndSyncRidePhotos(app, dao, rideId)
            }
            _toastMessage.tryEmit(app.getString(R.string.toast_photos_synced, count))
        }
    }

    fun rescanPhotosForAllRides() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val total = photoSyncMutex.withLock {
                var sum = 0
                dao.observeAllRides().first().forEach { ride ->
                    sum += MediaStorePhotoScanner.scanAndSyncRidePhotos(app, dao, ride.id)
                }
                sum
            }
            _toastMessage.tryEmit(app.getString(R.string.toast_photos_synced, total))
        }
    }

    fun renameRide(ride: RideEntity, newTitle: String) {
        if (newTitle.isBlank()) return
        viewModelScope.launch {
            dao.updateRide(ride.copy(title = newTitle.trim()))
        }
    }

    fun deleteRide(rideId: Long) {
        viewModelScope.launch {
            if (_selectedRideId.value == rideId) _selectedRideId.value = null
            dao.deleteRide(rideId)
            _toastMessage.tryEmit(getApplication<Application>().getString(R.string.toast_ride_deleted))
        }
    }

    fun mergeWithPreviousRide(currentRideId: Long) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val currentList = rides.value
            val idx = currentList.indexOfFirst { it.id == currentRideId }
            if (idx >= 0 && idx + 1 < currentList.size) {
                val olderRide = currentList[idx + 1]
                dao.mergeRides(targetRideId = olderRide.id, sourceRideId = currentRideId)
                _selectedRideId.value = olderRide.id
                _toastMessage.tryEmit(app.getString(R.string.toast_ride_merged, olderRide.title))
            } else {
                _toastMessage.tryEmit(app.getString(R.string.toast_no_adjacent_ride))
            }
        }
    }

    fun exportGpx(rideId: Long, onFinished: (() -> Unit)? = null) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val ok = RideExporter.exportRideGpxAndShare(app, dao, rideId)
            if (!ok) {
                _toastMessage.tryEmit(app.getString(R.string.toast_export_failed))
            }
            onFinished?.invoke()
        }
    }

    fun saveSingleGpxToUri(
        rideId: Long,
        targetUri: android.net.Uri,
        displayName: String,
        onFinished: (() -> Unit)? = null
    ) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val ok = RideExporter.writeSingleGpxToUri(app, dao, rideId, targetUri)
            if (ok) {
                _toastMessage.tryEmit(app.getString(R.string.toast_export_saved, displayName))
            } else {
                _toastMessage.tryEmit(app.getString(R.string.toast_export_failed))
            }
            onFinished?.invoke()
        }
    }

    fun shareBatchZip(rideIds: List<Long>, onFinished: (() -> Unit)? = null) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val count = RideExporter.exportBatchZipAndShare(app, dao, rideIds)
            if (count <= 0) {
                _toastMessage.tryEmit(app.getString(R.string.toast_export_failed))
            }
            onFinished?.invoke()
        }
    }

    fun saveBatchZipToUri(
        rideIds: List<Long>,
        targetUri: android.net.Uri,
        displayName: String,
        onFinished: (() -> Unit)? = null
    ) {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val count = RideExporter.writeBatchZipToUri(app, dao, rideIds, targetUri)
            if (count > 0) {
                _toastMessage.tryEmit(app.getString(R.string.toast_export_batch_saved, count, displayName))
            } else {
                _toastMessage.tryEmit(app.getString(R.string.toast_export_failed))
            }
            onFinished?.invoke()
        }
    }
}
