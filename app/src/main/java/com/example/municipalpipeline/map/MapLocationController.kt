package com.example.municipalpipeline.map

import android.content.Context
import android.graphics.Color
import android.location.Location
import android.util.Log
import com.amap.api.location.AMapLocation
import com.amap.api.location.AMapLocationClient
import com.amap.api.location.AMapLocationClientOption
import com.amap.api.location.AMapLocationListener
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.LocationSource
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.MyLocationStyle

class MapLocationController(context: Context) : LocationSource {
    private val appContext = context.applicationContext
    private var map: AMap? = null
    private var locationClient: AMapLocationClient? = null
    private var locationListener: LocationSource.OnLocationChangedListener? = null
    private var locating = false

    fun attach(map: AMap) {
        this.map = map
        ensurePrivacy()
        map.uiSettings.isMyLocationButtonEnabled = false
        map.myLocationStyle = MyLocationStyle().apply {
            myLocationType(MyLocationStyle.LOCATION_TYPE_LOCATION_ROTATE)
            strokeColor(Color.argb(0, 0, 0, 0))
            radiusFillColor(Color.argb(72, 27, 127, 92))
            interval(2000)
        }
    }

    fun onPause() {
        deactivate()
    }

    fun detach() {
        deactivate()
        map?.isMyLocationEnabled = false
        map = null
    }

    fun locateToCurrentPosition(onResult: (success: Boolean, message: String) -> Unit) {
        val map = map ?: run {
            onResult(false, "地图未就绪")
            return
        }
        if (locating) return

        locating = true
        val client = createClient()
        client.setLocationOption(
            AMapLocationClientOption().apply {
                locationMode = AMapLocationClientOption.AMapLocationMode.Hight_Accuracy
                isOnceLocation = true
                isOnceLocationLatest = true
                isNeedAddress = false
                httpTimeOut = 20_000
            },
        )
        client.setLocationListener(
            AMapLocationListener { location ->
                locating = false
                client.stopLocation()
                client.onDestroy()
                handleLocationResult(map, location, onResult)
            },
        )
        client.startLocation()
    }

    override fun activate(listener: LocationSource.OnLocationChangedListener) {
        locationListener = listener
        startContinuousUpdates()
    }

    override fun deactivate() {
        stopContinuousUpdates()
        locationListener = null
    }

    private fun handleLocationResult(
        map: AMap,
        location: AMapLocation?,
        onResult: (success: Boolean, message: String) -> Unit,
    ) {
        if (location == null || location.errorCode != 0) {
            val message = location?.errorInfo?.takeIf { it.isNotBlank() }
                ?: "定位失败（错误码 ${location?.errorCode ?: "未知"}）"
            Log.w(TAG, message)
            onResult(false, message)
            return
        }

        val latLng = LatLng(location.latitude, location.longitude)
        map.animateCamera(CameraUpdateFactory.newLatLngZoom(latLng, LOCATION_ZOOM))
        map.setLocationSource(this)
        map.isMyLocationEnabled = true
        onResult(true, "")
    }

    private fun startContinuousUpdates() {
        stopContinuousUpdates()
        val client = createClient()
        locationClient = client
        client.setLocationOption(
            AMapLocationClientOption().apply {
                locationMode = AMapLocationClientOption.AMapLocationMode.Hight_Accuracy
                isOnceLocation = false
                interval = 2000
                isNeedAddress = false
            },
        )
        client.setLocationListener(
            AMapLocationListener { location ->
                if (location == null || location.errorCode != 0) return@AMapLocationListener
                locationListener?.onLocationChanged(location.toAndroidLocation())
            },
        )
        client.startLocation()
    }

    private fun stopContinuousUpdates() {
        locationClient?.stopLocation()
        locationClient?.onDestroy()
        locationClient = null
    }

    private fun createClient(): AMapLocationClient {
        ensurePrivacy()
        return AMapLocationClient(appContext)
    }

    private fun ensurePrivacy() {
        AMapLocationClient.updatePrivacyShow(appContext, true, true)
        AMapLocationClient.updatePrivacyAgree(appContext, true)
    }

    private fun AMapLocation.toAndroidLocation(): Location {
        return Location(PROVIDER).apply {
            latitude = this@toAndroidLocation.latitude
            longitude = this@toAndroidLocation.longitude
            accuracy = this@toAndroidLocation.accuracy
            bearing = this@toAndroidLocation.bearing
            time = this@toAndroidLocation.time
        }
    }

    private companion object {
        const val TAG = "MapLocationController"
        const val PROVIDER = "amap"
        const val LOCATION_ZOOM = 17f
    }
}
