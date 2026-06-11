package com.example.municipalpipeline

import android.app.Application
import android.util.Log
import com.amap.api.location.AMapLocationClient
import com.amap.api.maps.MapsInitializer

class MunicipalPipelineApp : Application() {
    override fun onCreate() {
        super.onCreate()
        MapsInitializer.updatePrivacyShow(this, true, true)
        MapsInitializer.updatePrivacyAgree(this, true)
        AMapLocationClient.updatePrivacyShow(this, true, true)
        AMapLocationClient.updatePrivacyAgree(this, true)
        try {
            MapsInitializer.initialize(this)
        } catch (error: Throwable) {
            Log.e(TAG, "高德地图 SDK 预初始化失败", error)
        }
    }

    private companion object {
        const val TAG = "MunicipalPipelineApp"
    }
}
