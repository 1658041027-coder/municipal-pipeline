package com.example.municipalpipeline.data

import com.example.municipalpipeline.geo.CoordinateConverter

/**
 * 建索引专用：轻量扫描 GeoJSON 行，避免 JSONObject/JSONArray 解析（约 24 万点 + 29 万线时显著提速）。
 */
internal object GeoJsonlFastBBoxExtractor {
    private const val ENTITY_HANDLE_KEY = "\"EntityHandle\":\""
    private const val COORDINATES_KEY = "\"coordinates\":"
    private const val INDEX_BOUNDS_PAD_DEGREES = 0.00005

    data class FeatureMeta(
        val bounds: GcjBounds,
        val entityHandle: String,
    )

    fun extractFeatureMeta(
        line: String,
        fallbackId: String,
        geometryKind: GeometryKind,
    ): FeatureMeta? {
        val utm = extractProjectedBBox(line, geometryKind) ?: return null
        val handle = extractEntityHandle(line)?.ifBlank { null } ?: fallbackId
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

    private fun extractEntityHandle(line: String): String? {
        val start = line.indexOf(ENTITY_HANDLE_KEY)
        if (start < 0) return null
        val valueStart = start + ENTITY_HANDLE_KEY.length
        val valueEnd = line.indexOf('"', valueStart)
        if (valueEnd <= valueStart) return null
        return line.substring(valueStart, valueEnd)
    }

    private fun extractProjectedBBox(line: String, geometryKind: GeometryKind): ProjectedBBox? {
        val coordStart = line.indexOf(COORDINATES_KEY)
        if (coordStart < 0) return null
        var index = coordStart + COORDINATES_KEY.length
        while (index < line.length && line[index].isWhitespace()) index++
        if (index >= line.length || line[index] != '[') return null

        if (geometryKind == GeometryKind.POINT) {
            index++
            val easting = readDouble(line, index) ?: return null
            index = skipSeparators(line, easting.endIndex)
            val northing = readDouble(line, index) ?: return null
            return ProjectedBBox(
                easting.value,
                northing.value,
                easting.value,
                northing.value,
            )
        }

        val arrayEnd = findMatchingBracketEnd(line, index) ?: return null
        return scanProjectedNumbers(line, index + 1, arrayEnd)
    }

    private fun scanProjectedNumbers(line: String, start: Int, end: Int): ProjectedBBox? {
        var index = start
        var minEasting = Double.POSITIVE_INFINITY
        var minNorthing = Double.POSITIVE_INFINITY
        var maxEasting = Double.NEGATIVE_INFINITY
        var maxNorthing = Double.NEGATIVE_INFINITY
        var axis = 0
        var found = false

        while (index < end) {
            val ch = line[index]
            if (ch == '-' || ch.isDigit()) {
                val number = readDouble(line, index) ?: break
                when (axis % 3) {
                    0 -> {
                        minEasting = minOf(minEasting, number.value)
                        maxEasting = maxOf(maxEasting, number.value)
                        found = true
                    }
                    1 -> {
                        minNorthing = minOf(minNorthing, number.value)
                        maxNorthing = maxOf(maxNorthing, number.value)
                    }
                }
                axis++
                index = number.endIndex
                continue
            }
            index++
        }

        if (!found) return null
        return ProjectedBBox(minEasting, minNorthing, maxEasting, maxNorthing)
    }

    private fun findMatchingBracketEnd(line: String, openIndex: Int): Int? {
        var depth = 0
        var index = openIndex
        while (index < line.length) {
            when (line[index]) {
                '[' -> depth++
                ']' -> {
                    depth--
                    if (depth == 0) return index
                }
            }
            index++
        }
        return null
    }

    private fun skipSeparators(line: String, start: Int): Int {
        var index = start
        while (index < line.length && (line[index] == ',' || line[index].isWhitespace())) {
            index++
        }
        return index
    }

    private fun readDouble(line: String, start: Int): ParsedDouble? {
        var index = start
        if (index >= line.length) return null

        var negative = false
        if (line[index] == '-') {
            negative = true
            index++
        }

        var integerPart = 0L
        var fractionPart = 0.0
        var fractionDivisor = 10.0
        var hasDigit = false
        var inFraction = false

        while (index < line.length) {
            val ch = line[index]
            when {
                ch.isDigit() -> {
                    hasDigit = true
                    if (!inFraction) {
                        integerPart = integerPart * 10 + (ch.code - '0'.code)
                    } else {
                        fractionPart += (ch.code - '0'.code) / fractionDivisor
                        fractionDivisor *= 10.0
                    }
                }
                ch == '.' -> inFraction = true
                else -> break
            }
            index++
        }

        if (!hasDigit) return null
        var value = integerPart.toDouble() + fractionPart
        if (negative) value = -value
        return ParsedDouble(value, index)
    }

    private data class ParsedDouble(val value: Double, val endIndex: Int)

    private data class ProjectedBBox(
        val minEasting: Double,
        val minNorthing: Double,
        val maxEasting: Double,
        val maxNorthing: Double,
    )
}
