package com.example.municipalpipeline.data

import android.content.Context

/**
 * 兼容旧调用：全量加载仅用于测试。生产路径请使用 [PipelineDataStore] 按视野动态加载。
 */
class PipelineRepository(private val context: Context) {
    @Deprecated("Use PipelineDataStore.loadViewport for production")
    fun loadFromAssets(): PipelineLoadResult {
        val store = PipelineDataStore(context)
        val indexResult = store.prepareIndex()
        val extent = store.getDataExtent()
        val features = if (extent != null) {
            store.loadViewport(extent.expand(1.0), GeometryKind.entries.toSet()).features
        } else {
            emptyList()
        }
        return PipelineLoadResult(features, indexResult.fileStats)
    }
}
