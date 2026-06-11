package com.example.municipalpipeline.data

data class PipelineFileStats(
    val fileName: String,
    val geometryKind: GeometryKind,
    val totalInFile: Int,
    val loadedCount: Int,
    val truncated: Boolean,
)

data class PipelineLoadResult(
    val features: List<PipelineFeature>,
    val fileStats: List<PipelineFileStats>,
) {
    fun summaryText(): String = buildString {
        append("已加载 ${features.size} 个要素")
        fileStats.forEach { stat ->
            append(" · ")
            append(stat.geometryKind.displayName)
            append(" ")
            append(stat.loadedCount)
            if (stat.truncated) {
                append("/")
                append(stat.totalInFile)
            }
        }
    }
}
