package com.example.municipalpipeline.data

fun interface IndexProgressListener {
    fun onProgress(message: String)
}

fun interface IndexPartialReadyListener {
    /** 面要素索引完成，可先浏览地图 */
    fun onPolygonIndexReady(dataExtent: GcjBounds?)
}
