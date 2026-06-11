package com.example.municipalpipeline.map

import com.amap.api.maps.model.LatLng
import com.example.municipalpipeline.data.GcjBounds

object MapDefaults {
    /** 芜湖市朱家桥片区默认视野（无定位权限时使用） */
    val WUHU_ZHUJIAQIAO_CENTER = LatLng(31.353, 118.433)

    const val DEFAULT_ZOOM = 15f

    val WUHU_REGION_BOUNDS = GcjBounds(
        minLongitude = 118.38,
        minLatitude = 31.32,
        maxLongitude = 118.48,
        maxLatitude = 31.39,
    )
}
