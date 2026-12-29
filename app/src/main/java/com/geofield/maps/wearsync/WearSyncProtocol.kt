package com.geofield.maps.wearsync

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

object WearSyncPaths {
    const val DATA_MAP_STATE = "/amm/map_state"
    const val DATA_MAP_IMAGE = "/amm/map_image"
    const val DATA_PENDING_POINT_PREFIX = "/amm/pending_point/"
    const val MSG_ADD_POINT = "/amm/add_point"
    const val MSG_REQUEST_SYNC = "/amm/request_sync"
    const val MSG_FOCUS_POINT = "/amm/focus_point"
    const val MSG_REQUEST_MAP_TILE = "/amm/request_map_tile"
    const val MSG_MAP_TILE_RESPONSE = "/amm/map_tile_response"
    const val MSG_REMOTE_CAMERA = "/amm/remote_camera"
    const val MSG_GEOFENCE_ALERT = "/amm/geofence_alert"
    const val KEY_PAYLOAD = "payload_json"
    const val KEY_TIMESTAMP = "updated_at"
    const val KEY_MAP_ID = "map_id"
    const val KEY_MAP_IMAGE_ASSET = "map_image_asset"
}

sealed interface PhoneWearEvent {
    data class PointAddedFromWatch(val mapId: String, val pointId: String, val title: String) : PhoneWearEvent
    data class FocusPointRequested(val mapId: String, val pointId: String) : PhoneWearEvent
    data class RemoteCameraRequested(val pointTitle: String, val grade: String) : PhoneWearEvent
    data object SyncRequested : PhoneWearEvent
}

object WearSyncEventBus {
    private val _events = MutableSharedFlow<PhoneWearEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<PhoneWearEvent> = _events.asSharedFlow()

    fun emit(event: PhoneWearEvent) {
        _events.tryEmit(event)
    }
}
