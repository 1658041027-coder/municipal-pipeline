package com.example.municipalpipeline.data

data class IndexBuildResult(
    val fileStats: List<PipelineFileStats>,
    val totalIndexed: Int,
    val dataExtent: GcjBounds?,
    val durationMs: Long,
) {
    fun summaryText(): String = buildString {
        append("索引完成：共 $totalIndexed 个要素")
        fileStats.forEach { stat ->
            append(" · ")
            append(stat.geometryKind.displayName)
            append(" ")
            append(stat.totalInFile)
        }
        append("（")
        append(durationMs / 1000.0)
        append(" 秒）")
    }
}
