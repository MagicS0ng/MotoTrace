package com.mototrace.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mototrace.app.MotoTraceApp
import com.mototrace.app.data.MapTileConfig
import com.mototrace.app.data.MediaStorePhotoScanner
import com.mototrace.app.data.RideExporter
import com.mototrace.app.data.db.AppDatabase
import com.mototrace.app.data.db.RideEntity
import com.mototrace.app.data.db.RidePhotoEntity
import com.mototrace.app.data.db.TrackPointEntity
import com.mototrace.app.service.PassiveTrackingService
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val dao = AppDatabase.get(app).dao()
    private val mapStore = (app as MotoTraceApp).mapConfigStore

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

    private val _toastMessage = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val toastMessage: SharedFlow<String> = _toastMessage.asSharedFlow()

    fun selectRide(rideId: Long?) {
        _selectedRideId.value = rideId
    }

    fun updateMapConfig(config: MapTileConfig) {
        mapStore.update(config)
    }

    fun rescanPhotosForRide(rideId: Long) {
        viewModelScope.launch {
            val count = MediaStorePhotoScanner.scanAndSyncRidePhotos(getApplication(), dao, rideId)
            _toastMessage.tryEmit("📷 已同步 $count 张沿途照片")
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
            _toastMessage.tryEmit("已删除该段行程")
        }
    }

    fun mergeWithPreviousRide(currentRideId: Long) {
        viewModelScope.launch {
            val currentList = rides.value
            val idx = currentList.indexOfFirst { it.id == currentRideId }
            if (idx >= 0 && idx + 1 < currentList.size) {
                val olderRide = currentList[idx + 1]
                dao.mergeRides(targetRideId = olderRide.id, sourceRideId = currentRideId)
                _selectedRideId.value = olderRide.id
                _toastMessage.tryEmit("已合并至「${olderRide.title}」")
            } else {
                _toastMessage.tryEmit("没有可合并的相邻历史行程")
            }
        }
    }

    fun exportGpx(rideId: Long) {
        viewModelScope.launch {
            RideExporter.exportRideGpxAndShare(getApplication(), dao, rideId)
        }
    }

    fun exportBlogJson(rideId: Long) {
        viewModelScope.launch {
            RideExporter.exportHugoBlogJsonAndShare(getApplication(), dao, rideId)
        }
    }
}
