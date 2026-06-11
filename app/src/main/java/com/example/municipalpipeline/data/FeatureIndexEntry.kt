package com.example.municipalpipeline.data

data class FeatureIndexEntry(
    val sourceFile: String,
    val fileOffset: Long,
    val sourceLine: Int,
    val geometryKind: GeometryKind,
    val entityHandle: String,
    val bounds: GcjBounds,
)
