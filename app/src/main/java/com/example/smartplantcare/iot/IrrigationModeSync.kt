package com.example.smartplantcare.iot

/** Cloud config is a request; only device status confirms durable adoption. */
object IrrigationModeSync {
    fun isPending(snapshot: LiveDeviceSnapshot): Boolean =
        snapshot.config.autoIrrigationEnabled != snapshot.status.autoIrrigationEnabled ||
            (snapshot.config.autoIrrigationRequestId.isNotBlank() &&
                snapshot.config.autoIrrigationRequestId != snapshot.status.autoIrrigationRequestId)

    fun isConfirmed(snapshot: LiveDeviceSnapshot, requestId: String, enabled: Boolean): Boolean =
        requestId.isNotBlank() && !snapshot.isFromLocalCache &&
            IotDomainLogic.isDeviceOnlineFresh(snapshot) &&
            snapshot.status.autoIrrigationRequestId == requestId &&
            snapshot.status.autoIrrigationEnabled == enabled
}
