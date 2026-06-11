package com.example.municipalpipeline.data

import com.example.municipalpipeline.geo.CoordinateConverter
import org.json.JSONArray
import org.json.JSONObject

object GeoJsonlParser {
    fun parseFeature(
        line: String,
        sourceFile: String,
        sourceLine: Int,
        geometryKind: GeometryKind,
    ): PipelineFeature {
        val feature = JSONObject(line)
        val properties = feature.optJSONObject("properties") ?: JSONObject()
        val geometry = feature.getJSONObject("geometry")
        val parsedProperties = properties.keys().asSequence().associateWith { key ->
            properties.optString(key)
        }
        val entityHandle = properties.optString("EntityHandle", "line-$sourceLine")
        val layer = properties.optString("Layer", "未分类")
        val featureId = "$sourceFile:$entityHandle"

        return PipelineFeature(
            id = featureId,
            name = properties.optString("name", entityHandle),
            category = properties.optString("category", layer),
            sourceFile = sourceFile,
            sourceLine = sourceLine,
            geometryKind = geometryKind,
            properties = parsedProperties,
            geometry = parseGeometry(geometry, geometryKind),
        )
    }

    private fun parseGeometry(geometry: JSONObject, geometryKind: GeometryKind): PipelineGeometry {
        val type = geometry.getString("type")
        val coordinates = geometry.getJSONArray("coordinates")
        return when (type) {
            "Point" -> PipelineGeometry.Point(parseCoordinate(coordinates, geometryKind))
            "LineString" -> PipelineGeometry.LineString(parseCoordinateList(coordinates, geometryKind))
            "Polygon" -> PipelineGeometry.Polygon(parsePolygon(coordinates))
            "MultiLineString" -> PipelineGeometry.MultiLineString(parseMultiLineString(coordinates, geometryKind))
            "MultiPolygon" -> PipelineGeometry.MultiPolygon(parseMultiPolygon(coordinates))
            else -> error("Unsupported geometry type: $type")
        }
    }

    private fun parseMultiLineString(lines: JSONArray, geometryKind: GeometryKind): List<List<MapCoordinate>> {
        return (0 until lines.length()).map { index ->
            parseCoordinateList(lines.getJSONArray(index), geometryKind)
        }
    }

    private fun parseMultiPolygon(polygons: JSONArray): List<List<List<MapCoordinate>>> {
        return (0 until polygons.length()).map { index ->
            parsePolygon(polygons.getJSONArray(index))
        }
    }

    private fun parsePolygon(rings: JSONArray): List<List<MapCoordinate>> {
        return (0 until rings.length()).map { index ->
            parseCoordinateList(rings.getJSONArray(index), GeometryKind.POLYGON)
        }
    }

    private fun parseCoordinateList(coordinates: JSONArray, geometryKind: GeometryKind): List<MapCoordinate> {
        val maxCoords = when (geometryKind) {
            GeometryKind.LINE -> GeoJsonlParserConstants.MAX_COORDINATES_PER_LINE
            GeometryKind.POLYGON -> GeoJsonlParserConstants.MAX_COORDINATES_PER_RING
            GeometryKind.POINT -> 1
        }
        val step = maxOf(1, coordinates.length() / maxCoords)
        val parsed = mutableListOf<MapCoordinate>()
        var index = 0
        while (index < coordinates.length()) {
            parsed.add(parseCoordinate(coordinates.getJSONArray(index), geometryKind))
            index += step
        }
        if (coordinates.length() > 0 && (coordinates.length() - 1) % step != 0) {
            parsed.add(parseCoordinate(coordinates.getJSONArray(coordinates.length() - 1), geometryKind))
        }
        return parsed
    }

    private fun parseCoordinate(coordinate: JSONArray, geometryKind: GeometryKind): MapCoordinate {
        return CoordinateConverter.zhujiaqiaoProjectedToGcj02(
            easting = coordinate.getDouble(0),
            northing = coordinate.getDouble(1),
            geometryKind = geometryKind,
        )
    }
}

object GeoJsonlParserConstants {
    const val MAX_COORDINATES_PER_RING = 200
    const val MAX_COORDINATES_PER_LINE = 64
}
