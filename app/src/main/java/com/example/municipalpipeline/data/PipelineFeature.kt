package com.example.municipalpipeline.data

sealed interface PipelineGeometry {
    data class Point(val coordinate: MapCoordinate) : PipelineGeometry
    data class LineString(val coordinates: List<MapCoordinate>) : PipelineGeometry
    data class Polygon(val rings: List<List<MapCoordinate>>) : PipelineGeometry
    data class MultiLineString(val lines: List<List<MapCoordinate>>) : PipelineGeometry
    data class MultiPolygon(val polygons: List<List<List<MapCoordinate>>>) : PipelineGeometry
}

data class PipelineFeature(
    val id: String,
    val name: String,
    val category: String,
    val sourceFile: String,
    val sourceLine: Int,
    val geometryKind: GeometryKind,
    val properties: Map<String, String>,
    val geometry: PipelineGeometry,
)
