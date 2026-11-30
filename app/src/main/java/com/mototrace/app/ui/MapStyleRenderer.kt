package com.mototrace.app.ui

import com.mototrace.app.data.MapStyle
import org.json.JSONArray
import org.json.JSONObject
import org.maplibre.android.maps.Style

internal fun MapStyle.toStyleBuilder(): Style.Builder = when (this) {
    is MapStyle.Remote -> Style.Builder().fromUri(url)
    is MapStyle.Raster -> Style.Builder().fromJson(buildInlineRasterStyleJson(this))
}

private fun buildInlineRasterStyleJson(
    definition: MapStyle.Raster
): String {
    val srcObj = JSONObject()
    val layersArr = JSONArray()
    layersArr.put(
        JSONObject()
            .put("id", "bg")
            .put("type", "background")
            .put("paint", JSONObject().put("background-color", definition.backgroundColor))
    )
    definition.sources.forEach { (id, tiles, nearestResampling, opacity) ->
        val tArr = JSONArray()
        tiles.forEach { tArr.put(it) }
        srcObj.put(
            id,
            JSONObject()
                .put("type", "raster")
                .put("tiles", tArr)
                .put("tileSize", 256)
                .put("maxzoom", 18)
        )
        val layerObj = JSONObject()
            .put("id", "lyr_$id")
            .put("type", "raster")
            .put("source", id)
        val paintObj = JSONObject()
        if (nearestResampling) {
            paintObj.put("raster-resampling", "nearest")
        }
        if (opacity < 0.999f) {
            paintObj.put("raster-opacity", opacity.toDouble())
        }
        if (paintObj.length() > 0) {
            layerObj.put("paint", paintObj)
        }
        layersArr.put(layerObj)
    }
    return JSONObject()
        .put("version", 8)
        .put("sources", srcObj)
        .put("layers", layersArr)
        .toString()
}
