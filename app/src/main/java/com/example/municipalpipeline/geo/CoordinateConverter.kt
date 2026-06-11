package com.example.municipalpipeline.geo

import com.example.municipalpipeline.data.GeometryKind
import com.example.municipalpipeline.data.MapCoordinate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

object CoordinateConverter {
    /**
     * 芜湖朱家桥 CAD 导出平面坐标：CGCS2000 高斯-克吕格 3° 带，中央经线 118°35′E，东向加常数 500000。
     * 与文档中的 EPSG:32651（UTM 51N / 中央经线 123°E）不同；误用 32651 会使图层偏东约 400km。
     */
    private const val ZHUJIAQIAO_CENTRAL_MERIDIAN = 118.0 + 35.0 / 60.0
    private const val GAUSS_KRUGER_SCALE = 1.0
    private const val FALSE_EASTING = 500_000.0

    /**
     * 与底图对齐时的显示微调（单位：度，在 GCJ-02 结果上叠加）。
     * 向西：经度用负值；向南（地图上向下）：纬度用负值。
     * 芜湖一带约 31°N：300m 西 ≈ -0.0034°，300m 南 ≈ -0.0027°；500m 则约 -0.0057 / -0.0045。
     */
    private const val DISPLAY_OFFSET_LONGITUDE_DEGREES = -0.0034
    private const val DISPLAY_OFFSET_LATITUDE_DEGREES = -0.0027

    /**
     * 点、线、面共用显示偏移（在通用偏移之上叠加）。
     * 调整时改这里，三类要素会同步移动相同距离。
     */
    private const val LAYER_DISPLAY_EXTRA_OFFSET_LONGITUDE_DEGREES = -0.07965
    private const val LAYER_DISPLAY_EXTRA_OFFSET_LATITUDE_DEGREES = 0.00288

    private const val WGS84_A = 6378137.0
    private const val WGS84_ECC_SQUARED = 0.00669437999014
    private const val GCJ_A = 6378245.0
    private const val GCJ_EE = 0.00669342162296594323

    fun zhujiaqiaoProjectedToGcj02(
        easting: Double,
        northing: Double,
        geometryKind: GeometryKind? = null,
    ): MapCoordinate {
        val wgs84 = gaussKrugerToWgs84(
            easting = easting,
            northing = northing,
            centralMeridian = ZHUJIAQIAO_CENTRAL_MERIDIAN,
            scaleFactor = GAUSS_KRUGER_SCALE,
            falseEasting = FALSE_EASTING,
        )
        val gcj = wgs84ToGcj02(wgs84.longitude, wgs84.latitude)
        val useLayerOffset = when (geometryKind) {
            GeometryKind.POINT, GeometryKind.LINE, GeometryKind.POLYGON -> true
            null -> false
        }
        val extraLon = if (useLayerOffset) LAYER_DISPLAY_EXTRA_OFFSET_LONGITUDE_DEGREES else 0.0
        val extraLat = if (useLayerOffset) LAYER_DISPLAY_EXTRA_OFFSET_LATITUDE_DEGREES else 0.0
        return MapCoordinate(
            gcj.longitude + DISPLAY_OFFSET_LONGITUDE_DEGREES + extraLon,
            gcj.latitude + DISPLAY_OFFSET_LATITUDE_DEGREES + extraLat,
        )
    }

    @Deprecated(
        message = "数据并非 EPSG:32651，请使用 zhujiaqiaoProjectedToGcj02",
        replaceWith = ReplaceWith("zhujiaqiaoProjectedToGcj02(easting, northing)"),
    )
    fun epsg32651ToGcj02(easting: Double, northing: Double): MapCoordinate =
        zhujiaqiaoProjectedToGcj02(easting, northing)

    private fun gaussKrugerToWgs84(
        easting: Double,
        northing: Double,
        centralMeridian: Double,
        scaleFactor: Double,
        falseEasting: Double,
    ): MapCoordinate {
        val k0 = scaleFactor
        val eccPrimeSquared = WGS84_ECC_SQUARED / (1 - WGS84_ECC_SQUARED)
        val e1 = (1 - sqrt(1 - WGS84_ECC_SQUARED)) / (1 + sqrt(1 - WGS84_ECC_SQUARED))
        val x = easting - falseEasting
        val m = northing / k0
        val mu = m / (WGS84_A * (1 - WGS84_ECC_SQUARED / 4 - 3 * WGS84_ECC_SQUARED * WGS84_ECC_SQUARED / 64 - 5 * WGS84_ECC_SQUARED * WGS84_ECC_SQUARED * WGS84_ECC_SQUARED / 256))

        val phi1Rad = mu +
            (3 * e1 / 2 - 27 * e1 * e1 * e1 / 32) * sin(2 * mu) +
            (21 * e1 * e1 / 16 - 55 * e1 * e1 * e1 * e1 / 32) * sin(4 * mu) +
            (151 * e1 * e1 * e1 / 96) * sin(6 * mu)

        val n1 = WGS84_A / sqrt(1 - WGS84_ECC_SQUARED * sin(phi1Rad) * sin(phi1Rad))
        val t1 = tan(phi1Rad) * tan(phi1Rad)
        val c1 = eccPrimeSquared * cos(phi1Rad) * cos(phi1Rad)
        val r1 = WGS84_A * (1 - WGS84_ECC_SQUARED) / Math.pow(1 - WGS84_ECC_SQUARED * sin(phi1Rad) * sin(phi1Rad), 1.5)
        val d = x / (n1 * k0)

        val lat = phi1Rad - (n1 * tan(phi1Rad) / r1) *
            (d * d / 2 - (5 + 3 * t1 + 10 * c1 - 4 * c1 * c1 - 9 * eccPrimeSquared) * d * d * d * d / 24 +
                (61 + 90 * t1 + 298 * c1 + 45 * t1 * t1 - 252 * eccPrimeSquared - 3 * c1 * c1) * d * d * d * d * d * d / 720)
        val lon = Math.toRadians(centralMeridian) +
            (d - (1 + 2 * t1 + c1) * d * d * d / 6 +
                (5 - 2 * c1 + 28 * t1 - 3 * c1 * c1 + 8 * eccPrimeSquared + 24 * t1 * t1) * d * d * d * d * d / 120) / cos(phi1Rad)

        return MapCoordinate(Math.toDegrees(lon), Math.toDegrees(lat))
    }

    private fun wgs84ToGcj02(lon: Double, lat: Double): MapCoordinate {
        if (outsideChina(lon, lat)) return MapCoordinate(lon, lat)

        var dLat = transformLat(lon - 105.0, lat - 35.0)
        var dLon = transformLon(lon - 105.0, lat - 35.0)
        val radLat = lat / 180.0 * PI
        var magic = sin(radLat)
        magic = 1 - GCJ_EE * magic * magic
        val sqrtMagic = sqrt(magic)
        dLat = (dLat * 180.0) / ((GCJ_A * (1 - GCJ_EE)) / (magic * sqrtMagic) * PI)
        dLon = (dLon * 180.0) / (GCJ_A / sqrtMagic * cos(radLat) * PI)
        return MapCoordinate(lon + dLon, lat + dLat)
    }

    private fun outsideChina(lon: Double, lat: Double): Boolean {
        return lon < 72.004 || lon > 137.8347 || lat < 0.8293 || lat > 55.8271
    }

    private fun transformLat(x: Double, y: Double): Double {
        var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
        ret += (160.0 * sin(y / 12.0 * PI) + 320 * sin(y * PI / 30.0)) * 2.0 / 3.0
        return ret
    }

    private fun transformLon(x: Double, y: Double): Double {
        var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
        ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
        ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
        ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
        return ret
    }
}
