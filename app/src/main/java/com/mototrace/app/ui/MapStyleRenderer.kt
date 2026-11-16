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
    definition.sources.forEach { (id, tiles) ->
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
        layersArr.put(
            JSONObject()
                .put("id", "lyr_$id")
                .put("type", "raster")
                .put("source", id)
        )
    }
    return JSONObject()
        .put("version", 8)
        .put("sources", srcObj)
        .put("layers", layersArr)
        .toString()
}
