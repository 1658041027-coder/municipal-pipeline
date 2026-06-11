package com.example.municipalpipeline.data

data class ViewportLoadResult(
    val features: List<PipelineFeature>,
    val displayedCount: Int,
    val totalInViewport: Int,
    val truncatedKinds: Set<GeometryKind>,
    /** 用户已开启图层，但空间索引尚未包含的类型（后台仍在建索引） */
    val pendingIndexKinds: Set<GeometryKind> = emptySet(),
) {
    fun summaryText(): String {
        val byKind = features.groupingBy { it.geometryKind }.eachCount()
        val pointCount = byKind[GeometryKind.POINT] ?: 0
        val lineCount = byKind[GeometryKind.LINE] ?: 0
        val polygonCount = byKind[GeometryKind.POLYGON] ?: 0
        val kindDetail = "点 $pointCount / 线 $lineCount / 面 $polygonCount"
        val pending = pendingIndexKinds.joinToString("、") { it.displayName }
        val pendingNote = if (pending.isEmpty()) {
            ""
        } else {
            "；${pending}索引未完成"
        }
        val truncated = truncatedKinds.joinToString("、") { it.displayName }
        return if (truncatedKinds.isEmpty()) {
            "视野内 $kindDetail（共 $displayedCount）$pendingNote"
        } else {
            "视野内 $kindDetail（显示 $displayedCount / 约 $totalInViewport，$truncated 已达上限）$pendingNote"
        }
    }

    fun emptyDetailHint(): String {
        if (pendingIndexKinds.isNotEmpty()) {
            val pending = pendingIndexKinds.joinToString("、") { it.displayName }
            return "暂无管线要素（${pending}仍在建索引，约每 2 万条可查询一批；请稍候或放大到管线区域）"
        }
        return "暂无管线要素（可放大视野或拖动地图到管线区域）"
    }
}
