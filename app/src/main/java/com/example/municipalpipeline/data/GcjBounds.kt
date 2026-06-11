package com.example.municipalpipeline.data

import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.LatLngBounds

data class GcjBounds(
    val minLongitude: Double,
    val minLatitude: Double,
    val maxLongitude: Double,
    val maxLatitude: Double,
) {
    fun intersects(other: GcjBounds): Boolean {
        return minLongitude <= other.maxLongitude &&
            maxLongitude >= other.minLongitude &&
            minLatitude <= other.maxLatitude &&
            maxLatitude >= other.minLatitude
    }

    fun pad(degrees: Double): GcjBounds {
        return GcjBounds(
            minLongitude = minLongitude - degrees,
            minLatitude = minLatitude - degrees,
            maxLongitude = maxLongitude + degrees,
            maxLatitude = maxLatitude + degrees,
        )
    }

    fun expand(ratio: Double): GcjBounds {
        val lonPad = (maxLongitude - minLongitude) * ratio
        val latPad = (maxLatitude - minLatitude) * ratio
        return GcjBounds(
            minLongitude = minLongitude - lonPad,
            minLatitude = minLatitude - latPad,
            maxLongitude = maxLongitude + lonPad,
            maxLatitude = maxLatitude + latPad,
        )
    }

    fun include(coordinate: MapCoordinate): GcjBounds {
        return GcjBounds(
            minLongitude = minOf(minLongitude, coordinate.longitude),
            minLatitude = minOf(minLatitude, coordinate.latitude),
            maxLongitude = maxOf(maxLongitude, coordinate.longitude),
            maxLatitude = maxOf(maxLatitude, coordinate.latitude),
        )
    }

    fun merge(other: GcjBounds): GcjBounds {
        return GcjBounds(
            minLongitude = minOf(minLongitude, other.minLongitude),
            minLatitude = minOf(minLatitude, other.minLatitude),
            maxLongitude = maxOf(maxLongitude, other.maxLongitude),
            maxLatitude = maxOf(maxLatitude, other.maxLatitude),
        )
    }

    companion object {
        fun merge(first: GcjBounds?, second: GcjBounds): GcjBounds {
            return first?.merge(second) ?: second
        }

        fun fromLatLngBounds(bounds: LatLngBounds): GcjBounds {
            val southwest = bounds.southwest
            val northeast = bounds.northeast
            return GcjBounds(
                minLongitude = southwest.longitude,
                minLatitude = southwest.latitude,
                maxLongitude = northeast.longitude,
                maxLatitude = northeast.latitude,
            )
        }

        fun fromCorners(corners: List<LatLng>): GcjBounds? {
            if (corners.isEmpty()) return null
            var minLon = corners.first().longitude
            var maxLon = minLon
            var minLat = corners.first().latitude
            var maxLat = minLat
            corners.forEach { corner ->
                minLon = minOf(minLon, corner.longitude)
                maxLon = maxOf(maxLon, corner.longitude)
                minLat = minOf(minLat, corner.latitude)
                maxLat = maxOf(maxLat, corner.latitude)
            }
            return GcjBounds(minLon, minLat, maxLon, maxLat)
        }
    }
}
