package com.example.municipalpipeline.data

import com.example.municipalpipeline.geo.CoordinateConverter
import org.json.JSONArray
import org.json.JSONObject

internal object GeoJsonlBBoxExtractor {
    data class UtmBBox(
        val minEasting: Double,
        val minNorthing: Double,
        val maxEasting: Double,
        val maxNorthing: Double,
    )

    data class FeatureMeta(
        val bounds: GcjBounds,
        val entityHandle: String,
    )

    fun extractFeatureMeta(
        line: String,
        fallbackId: String,
        geometryKind: GeometryKind,
    ): FeatureMeta? {
        val utm = extractUtmBBox(line) ?: return null
        val handle = runCatching {
            JSONObject(line).optJSONObject("properties")?.optString("EntityHandle").orEmpty()
        }.getOrDefault("").ifBlank { fallbackId }
        val southWest = CoordinateConverter.zhujiaqiaoProjectedToGcj02(
            utm.minEasting,
            utm.minNorthing,
            geometryKind,
        )
        val northEast = CoordinateConverter.zhujiaqiaoProjectedToGcj02(
            utm.maxEasting,
            utm.maxNorthing,
            geometryKind,
        )
        val bounds = GcjBounds(
            minLongitude = minOf(southWest.longitude, northEast.longitude),
            minLatitude = minOf(southWest.latitude, northEast.latitude),
            maxLongitude = maxOf(southWest.longitude, northEast.longitude),
            maxLatitude = maxOf(southWest.latitude, northEast.latitude),
        ).pad(INDEX_BOUNDS_PAD_DEGREES)
        return FeatureMeta(bounds = bounds, entityHandle = handle)
    }

    private fun extractUtmBBox(line: String): UtmBBox? {
        return runCatching {
            val geometry = JSONObject(line).getJSONObject("geometry")
            val coordinates = geometry.getJSONArray("coordinates")
            when (geometry.getString("type")) {
                "Point" -> bboxOfPoint(coordinates)
                "LineString" -> bboxOfCoordinateList(coordinates)
                "Polygon" -> bboxOfPolygon(coordinates)
                "MultiLineString" -> bboxOfMultiLineString(coordinates)
                "MultiPolygon" -> bboxOfMultiPolygon(coordinates)
                else -> null
            }
        }.getOrNull()
    }

    private fun bboxOfPoint(coordinates: JSONArray): UtmBBox {
        return bboxOfTriple(coordinates)
    }

    private fun bboxOfMultiLineString(lines: JSONArray): UtmBBox? {
        var result: UtmBBox? = null
        for (index in 0 until lines.length()) {
            result = merge(result, bboxOfCoordinateList(lines.getJSONArray(index)))
        }
        return result
    }

    private fun bboxOfMultiPolygon(polygons: JSONArray): UtmBBox? {
        var result: UtmBBox? = null
        for (index in 0 until polygons.length()) {
            result = merge(result, bboxOfPolygon(polygons.getJSONArray(index)))
        }
        return result
    }

    private fun bboxOfPolygon(rings: JSONArray): UtmBBox? {
        if (rings.length() == 0) return null
        return bboxOfCoordinateList(rings.getJSONArray(0))
    }

    private fun bboxOfCoordinateList(coordinates: JSONArray): UtmBBox? {
        var result: UtmBBox? = null
        for (index in 0 until coordinates.length()) {
            result = merge(result, bboxOfTriple(coordinates.getJSONArray(index)))
        }
        return result
    }

    private fun bboxOfTriple(coordinate: JSONArray): UtmBBox {
        val easting = coordinate.getDouble(0)
        val northing = coordinate.getDouble(1)
        return UtmBBox(easting, northing, easting, northing)
    }

    private const val INDEX_BOUNDS_PAD_DEGREES = 0.00005

    private fun merge(first: UtmBBox?, second: UtmBBox?): UtmBBox? {
        if (first == null) return second
        if (second == null) return first
        return UtmBBox(
            minEasting = minOf(first.minEasting, second.minEasting),
            minNorthing = minOf(first.minNorthing, second.minNorthing),
            maxEasting = maxOf(first.maxEasting, second.maxEasting),
            maxNorthing = maxOf(first.maxNorthing, second.maxNorthing),
        )
    }
}
