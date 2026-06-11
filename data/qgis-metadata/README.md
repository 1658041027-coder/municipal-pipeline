# QGIS 元数据（.qmd）

本目录存放从 QGIS 导出的 `.qmd` 侧车文件，**不参与 Android 应用运行时加载**。

应用只读取 `app/src/main/assets/` 下的 `.geojsonl` 文件。

若仅在 QGIS 中维护数据，可保留 `.qmd` 于此目录；打包 APK 时无需包含它们。
