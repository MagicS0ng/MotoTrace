package com.mototrace.app.ui

import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

private fun roundedIcon(
    name: String,
    autoMirror: Boolean = false,
    block: ImageVector.Builder.() -> Unit
): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
    autoMirror = autoMirror
).apply(block).build()

private var _callMerge: ImageVector? = null
val Icons.AutoMirrored.Rounded.CallMerge: ImageVector
    get() = _callMerge ?: roundedIcon("AutoMirrored.Rounded.CallMerge", autoMirror = true) {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f
        ) {
            moveTo(17.7f, 19.7f)
            curveToRelative(0.39f, -0.39f, 0.39f, -1.02f, 0f, -1.41f)
            lineToRelative(-2.7f, -2.7f)
            lineTo(13.59f, 17.0f)
            lineToRelative(2.7f, 2.7f)
            curveToRelative(0.39f, 0.39f, 1.03f, 0.39f, 1.41f, 0f)
            close()
            moveTo(8.71f, 8.0f)
            horizontalLineTo(11.0f)
            verticalLineToRelative(5.59f)
            lineToRelative(-4.71f, 4.7f)
            curveToRelative(-0.39f, 0.39f, -0.39f, 1.02f, 0f, 1.41f)
            curveToRelative(0.39f, 0.39f, 1.02f, 0.39f, 1.41f, 0f)
            lineToRelative(5.3f, -5.3f)
            verticalLineTo(8.0f)
            horizontalLineToRelative(2.29f)
            curveToRelative(0.45f, 0f, 0.67f, -0.54f, 0.35f, -0.85f)
            lineToRelative(-3.29f, -3.29f)
            curveToRelative(-0.2f, -0.2f, -0.51f, -0.2f, -0.71f, 0f)
            lineTo(8.35f, 7.15f)
            curveToRelative(-0.31f, 0.31f, -0.09f, 0.85f, 0.36f, 0.85f)
            close()
        }
    }.also { _callMerge = it }

private var _bluetooth: ImageVector? = null
val Icons.Rounded.Bluetooth: ImageVector
    get() = _bluetooth ?: roundedIcon("Rounded.Bluetooth") {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f
        ) {
            moveTo(17.0f, 7.0f)
            lineToRelative(-4.29f, -4.29f)
            curveToRelative(-0.63f, -0.63f, -1.71f, -0.19f, -1.71f, 0.7f)
            verticalLineToRelative(6.18f)
            lineTo(7.11f, 5.7f)
            curveToRelative(-0.39f, -0.39f, -1.02f, -0.39f, -1.41f, 0f)
            curveToRelative(-0.39f, 0.39f, -0.39f, 1.02f, 0f, 1.41f)
            lineTo(10.59f, 12.0f)
            lineTo(5.7f, 16.89f)
            curveToRelative(-0.39f, 0.39f, -0.39f, 1.02f, 0f, 1.41f)
            curveToRelative(0.39f, 0.39f, 1.02f, 0.39f, 1.41f, 0f)
            lineTo(11.0f, 14.41f)
            verticalLineToRelative(6.18f)
            curveToRelative(0f, 0.89f, 1.08f, 1.34f, 1.71f, 0.71f)
            lineTo(17.0f, 17.0f)
            curveToRelative(0.39f, -0.39f, 0.39f, -1.02f, 0f, -1.41f)
            lineTo(13.41f, 12.0f)
            lineTo(17.0f, 8.42f)
            curveToRelative(0.39f, -0.39f, 0.39f, -1.03f, 0f, -1.42f)
            close()
            moveTo(13.0f, 5.83f)
            lineToRelative(1.88f, 1.88f)
            lineTo(13.0f, 9.59f)
            lineTo(13.0f, 5.83f)
            close()
            moveTo(14.88f, 16.29f)
            lineTo(13.0f, 18.17f)
            verticalLineToRelative(-3.76f)
            lineToRelative(1.88f, 1.88f)
            close()
        }
    }.also { _bluetooth = it }

private var _centerFocusStrong: ImageVector? = null
val Icons.Rounded.CenterFocusStrong: ImageVector
    get() = _centerFocusStrong ?: roundedIcon("Rounded.CenterFocusStrong") {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f
        ) {
            moveTo(12.0f, 8.0f)
            curveToRelative(-2.21f, 0f, -4.0f, 1.79f, -4.0f, 4.0f)
            reflectiveCurveToRelative(1.79f, 4.0f, 4.0f, 4.0f)
            reflectiveCurveToRelative(4.0f, -1.79f, 4.0f, -4.0f)
            reflectiveCurveToRelative(-1.79f, -4.0f, -4.0f, -4.0f)
            close()
            moveTo(4.0f, 15.0f)
            curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
            verticalLineToRelative(3.0f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(3.0f)
            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            lineTo(6.0f, 19.0f)
            curveToRelative(-0.55f, 0f, -1.0f, -0.45f, -1.0f, -1.0f)
            verticalLineToRelative(-2.0f)
            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
            close()
            moveTo(5.0f, 6.0f)
            curveToRelative(0f, -0.55f, 0.45f, -1.0f, 1f, -1.0f)
            horizontalLineToRelative(2f)
            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            lineTo(5.0f, 3.0f)
            curveToRelative(-1.1f, 0f, -2.0f, 0.9f, -2.0f, 2f)
            verticalLineToRelative(3.0f)
            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
            reflectiveCurveToRelative(1f, -0.45f, 1f, -1.0f)
            lineTo(5.0f, 6.0f)
            close()
            moveTo(19.0f, 3.0f)
            horizontalLineToRelative(-3.0f)
            curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
            reflectiveCurveToRelative(0.45f, 1f, 1f, 1f)
            horizontalLineToRelative(2f)
            curveToRelative(0.55f, 0f, 1f, 0.45f, 1f, 1f)
            verticalLineToRelative(2f)
            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
            reflectiveCurveToRelative(1f, -0.45f, 1f, -1.0f)
            lineTo(21.0f, 5.0f)
            curveToRelative(0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
            close()
            moveTo(19.0f, 18.0f)
            curveToRelative(0f, 0.55f, -0.45f, 1f, -1.0f, 1f)
            horizontalLineToRelative(-2.0f)
            curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
            reflectiveCurveToRelative(0.45f, 1f, 1f, 1f)
            horizontalLineToRelative(3.0f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
            verticalLineToRelative(-3.0f)
            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
            reflectiveCurveToRelative(-1.0f, 0.45f, -1.0f, 1f)
            verticalLineToRelative(2f)
            close()
        }
    }.also { _centerFocusStrong = it }

private var _deleteOutline: ImageVector? = null
val Icons.Rounded.DeleteOutline: ImageVector
    get() = _deleteOutline ?: roundedIcon("Rounded.DeleteOutline") {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f
        ) {
            moveTo(6.0f, 19.0f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(8.0f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
            lineTo(18.0f, 9.0f)
            curveToRelative(0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
            lineTo(8.0f, 7.0f)
            curveToRelative(-1.1f, 0f, -2.0f, 0.9f, -2.0f, 2f)
            verticalLineToRelative(10.0f)
            close()
            moveTo(9.0f, 9.0f)
            horizontalLineToRelative(6.0f)
            curveToRelative(0.55f, 0f, 1f, 0.45f, 1f, 1f)
            verticalLineToRelative(8.0f)
            curveToRelative(0f, 0.55f, -0.45f, 1f, -1.0f, 1f)
            lineTo(9.0f, 19.0f)
            curveToRelative(-0.55f, 0f, -1.0f, -0.45f, -1.0f, -1.0f)
            verticalLineToRelative(-8.0f)
            curveToRelative(0f, -0.55f, 0.45f, -1.0f, 1f, -1.0f)
            close()
            moveTo(15.5f, 4.0f)
            lineToRelative(-0.71f, -0.71f)
            curveToRelative(-0.18f, -0.18f, -0.44f, -0.29f, -0.7f, -0.29f)
            lineTo(9.91f, 3.0f)
            curveToRelative(-0.26f, 0f, -0.52f, 0.11f, -0.7f, 0.29f)
            lineTo(8.5f, 4.0f)
            lineTo(6.0f, 4.0f)
            curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
            reflectiveCurveToRelative(0.45f, 1f, 1f, 1f)
            horizontalLineToRelative(12.0f)
            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            horizontalLineToRelative(-2.5f)
            close()
        }
    }.also { _deleteOutline = it }

private var _headset: ImageVector? = null
val Icons.Rounded.Headset: ImageVector
    get() = _headset ?: roundedIcon("Rounded.Headset") {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f
        ) {
            moveTo(11.4f, 1.02f)
            curveTo(6.62f, 1.33f, 3.0f, 5.52f, 3.0f, 10.31f)
            verticalLineTo(17.0f)
            curveToRelative(0f, 1.66f, 1.34f, 3.0f, 3.0f, 3.0f)
            horizontalLineToRelative(1f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
            verticalLineToRelative(-4.0f)
            curveToRelative(0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
            horizontalLineTo(5.0f)
            verticalLineToRelative(-1.71f)
            curveTo(5.0f, 6.45f, 7.96f, 3.11f, 11.79f, 3.0f)
            curveTo(15.76f, 2.89f, 19.0f, 6.06f, 19.0f, 10.0f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(-2.0f)
            curveToRelative(-1.1f, 0f, -2.0f, 0.9f, -2.0f, 2f)
            verticalLineToRelative(4.0f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(1f)
            curveToRelative(1.66f, 0f, 3.0f, -1.34f, 3.0f, -3.0f)
            verticalLineToRelative(-7.0f)
            curveToRelative(0f, -5.17f, -4.36f, -9.32f, -9.6f, -8.98f)
            close()
        }
    }.also { _headset = it }

private var _layers: ImageVector? = null
val Icons.Rounded.Layers: ImageVector
    get() = _layers ?: roundedIcon("Rounded.Layers") {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f
        ) {
            moveTo(12.6f, 18.06f)
            curveToRelative(-0.36f, 0.28f, -0.87f, 0.28f, -1.23f, 0f)
            lineToRelative(-6.15f, -4.78f)
            curveToRelative(-0.36f, -0.28f, -0.86f, -0.28f, -1.22f, 0f)
            curveToRelative(-0.51f, 0.4f, -0.51f, 1.17f, 0f, 1.57f)
            lineToRelative(6.76f, 5.26f)
            curveToRelative(0.72f, 0.56f, 1.73f, 0.56f, 2.46f, 0f)
            lineToRelative(6.76f, -5.26f)
            curveToRelative(0.51f, -0.4f, 0.51f, -1.17f, 0f, -1.57f)
            lineToRelative(-0.01f, -0.01f)
            curveToRelative(-0.36f, -0.28f, -0.86f, -0.28f, -1.22f, 0f)
            lineToRelative(-6.15f, 4.79f)
            close()
            moveTo(13.23f, 15.04f)
            lineToRelative(6.76f, -5.26f)
            curveToRelative(0.51f, -0.4f, 0.51f, -1.18f, 0f, -1.58f)
            lineToRelative(-6.76f, -5.26f)
            curveToRelative(-0.72f, -0.56f, -1.73f, -0.56f, -2.46f, 0f)
            lineTo(4.01f, 8.21f)
            curveToRelative(-0.51f, 0.4f, -0.51f, 1.18f, 0f, 1.58f)
            lineToRelative(6.76f, 5.26f)
            curveToRelative(0.72f, 0.56f, 1.74f, 0.56f, 2.46f, -0.01f)
            close()
        }
    }.also { _layers = it }

private var _moreHoriz: ImageVector? = null
val Icons.Rounded.MoreHoriz: ImageVector
    get() = _moreHoriz ?: roundedIcon("Rounded.MoreHoriz") {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f
        ) {
            moveTo(6.0f, 10.0f)
            curveToRelative(-1.1f, 0f, -2.0f, 0.9f, -2.0f, 2f)
            reflectiveCurveToRelative(0.9f, 2f, 2f, 2f)
            reflectiveCurveToRelative(2f, -0.9f, 2f, -2.0f)
            reflectiveCurveToRelative(-0.9f, -2.0f, -2.0f, -2.0f)
            close()
            moveTo(18.0f, 10.0f)
            curveToRelative(-1.1f, 0f, -2.0f, 0.9f, -2.0f, 2f)
            reflectiveCurveToRelative(0.9f, 2f, 2f, 2f)
            reflectiveCurveToRelative(2f, -0.9f, 2f, -2.0f)
            reflectiveCurveToRelative(-0.9f, -2.0f, -2.0f, -2.0f)
            close()
            moveTo(12.0f, 10.0f)
            curveToRelative(-1.1f, 0f, -2.0f, 0.9f, -2.0f, 2f)
            reflectiveCurveToRelative(0.9f, 2f, 2f, 2f)
            reflectiveCurveToRelative(2f, -0.9f, 2f, -2.0f)
            reflectiveCurveToRelative(-0.9f, -2.0f, -2.0f, -2.0f)
            close()
        }
    }.also { _moreHoriz = it }

private var _musicNote: ImageVector? = null
val Icons.Rounded.MusicNote: ImageVector
    get() = _musicNote ?: roundedIcon("Rounded.MusicNote") {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f
        ) {
            moveTo(12.0f, 5.0f)
            verticalLineToRelative(8.55f)
            curveToRelative(-0.94f, -0.54f, -2.1f, -0.75f, -3.33f, -0.32f)
            curveToRelative(-1.34f, 0.48f, -2.37f, 1.67f, -2.61f, 3.07f)
            curveToRelative(-0.46f, 2.74f, 1.86f, 5.08f, 4.59f, 4.65f)
            curveToRelative(1.96f, -0.31f, 3.35f, -2.11f, 3.35f, -4.1f)
            verticalLineTo(7.0f)
            horizontalLineToRelative(2f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
            reflectiveCurveToRelative(-0.9f, -2.0f, -2.0f, -2.0f)
            horizontalLineToRelative(-2.0f)
            curveToRelative(-1.1f, 0f, -2.0f, 0.9f, -2.0f, 2f)
            close()
        }
    }.also { _musicNote = it }

private var _myLocation: ImageVector? = null
val Icons.Rounded.MyLocation: ImageVector
    get() = _myLocation ?: roundedIcon("Rounded.MyLocation") {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f
        ) {
            moveTo(12.0f, 8.0f)
            curveToRelative(-2.21f, 0f, -4.0f, 1.79f, -4.0f, 4.0f)
            reflectiveCurveToRelative(1.79f, 4.0f, 4.0f, 4.0f)
            reflectiveCurveToRelative(4.0f, -1.79f, 4.0f, -4.0f)
            reflectiveCurveToRelative(-1.79f, -4.0f, -4.0f, -4.0f)
            close()
            moveTo(20.94f, 11.0f)
            curveToRelative(-0.46f, -4.17f, -3.77f, -7.48f, -7.94f, -7.94f)
            lineTo(13.0f, 2f)
            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
            reflectiveCurveToRelative(-1.0f, 0.45f, -1.0f, 1f)
            verticalLineToRelative(1.06f)
            curveTo(6.83f, 3.52f, 3.52f, 6.83f, 3.06f, 11.0f)
            lineTo(2f, 11.0f)
            curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
            reflectiveCurveToRelative(0.45f, 1f, 1f, 1f)
            horizontalLineToRelative(1.06f)
            curveToRelative(0.46f, 4.17f, 3.77f, 7.48f, 7.94f, 7.94f)
            lineTo(11.0f, 22.0f)
            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
            reflectiveCurveToRelative(1f, -0.45f, 1f, -1.0f)
            verticalLineToRelative(-1.06f)
            curveToRelative(4.17f, -0.46f, 7.48f, -3.77f, 7.94f, -7.94f)
            lineTo(22.0f, 13.0f)
            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            horizontalLineToRelative(-1.06f)
            close()
            moveTo(12.0f, 19.0f)
            curveToRelative(-3.87f, 0f, -7.0f, -3.13f, -7.0f, -7.0f)
            reflectiveCurveToRelative(3.13f, -7.0f, 7.0f, -7.0f)
            reflectiveCurveToRelative(7.0f, 3.13f, 7.0f, 7.0f)
            reflectiveCurveToRelative(-3.13f, 7.0f, -7.0f, 7.0f)
            close()
        }
    }.also { _myLocation = it }

private var _pause: ImageVector? = null
val Icons.Rounded.Pause: ImageVector
    get() = _pause ?: roundedIcon("Rounded.Pause") {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f
        ) {
            moveTo(8.0f, 19.0f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
            lineTo(10.0f, 7.0f)
            curveToRelative(0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
            reflectiveCurveToRelative(-2.0f, 0.9f, -2.0f, 2f)
            verticalLineToRelative(10.0f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            close()
            moveTo(14.0f, 7.0f)
            verticalLineToRelative(10.0f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            reflectiveCurveToRelative(2f, -0.9f, 2f, -2.0f)
            lineTo(18.0f, 7.0f)
            curveToRelative(0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
            reflectiveCurveToRelative(-2.0f, 0.9f, -2.0f, 2f)
            close()
        }
    }.also { _pause = it }

private var _photoCamera: ImageVector? = null
val Icons.Rounded.PhotoCamera: ImageVector
    get() = _photoCamera ?: roundedIcon("Rounded.PhotoCamera") {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f
        ) {
            moveTo(12.0f, 12.0f)
            moveToRelative(-3.0f, 0f)
            arcToRelative(3.0f, 3.0f, 0f, true, true, 6.0f, 0f)
            arcToRelative(3.0f, 3.0f, 0f, true, true, -6.0f, 0f)
        }
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f
        ) {
            moveTo(20.0f, 4.0f)
            horizontalLineToRelative(-3.17f)
            lineToRelative(-1.24f, -1.35f)
            curveToRelative(-0.37f, -0.41f, -0.91f, -0.65f, -1.47f, -0.65f)
            lineTo(9.88f, 2f)
            curveToRelative(-0.56f, 0f, -1.1f, 0.24f, -1.48f, 0.65f)
            lineTo(7.17f, 4.0f)
            lineTo(4.0f, 4.0f)
            curveToRelative(-1.1f, 0f, -2.0f, 0.9f, -2.0f, 2f)
            verticalLineToRelative(12.0f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(16.0f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
            lineTo(22.0f, 6.0f)
            curveToRelative(0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
            close()
            moveTo(12.0f, 17.0f)
            curveToRelative(-2.76f, 0f, -5.0f, -2.24f, -5.0f, -5.0f)
            reflectiveCurveToRelative(2.24f, -5.0f, 5.0f, -5.0f)
            reflectiveCurveToRelative(5.0f, 2.24f, 5.0f, 5.0f)
            reflectiveCurveToRelative(-2.24f, 5.0f, -5.0f, 5.0f)
            close()
        }
    }.also { _photoCamera = it }

private var _photoLibrary: ImageVector? = null
val Icons.Rounded.PhotoLibrary: ImageVector
    get() = _photoLibrary ?: roundedIcon("Rounded.PhotoLibrary") {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f
        ) {
            moveTo(22.0f, 16.0f)
            lineTo(22.0f, 4.0f)
            curveToRelative(0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
            lineTo(8.0f, 2f)
            curveToRelative(-1.1f, 0f, -2.0f, 0.9f, -2.0f, 2f)
            verticalLineToRelative(12.0f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(12.0f)
            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
            close()
            moveTo(11.4f, 12.53f)
            lineToRelative(1.63f, 2.18f)
            lineToRelative(2.58f, -3.22f)
            curveToRelative(0.2f, -0.25f, 0.58f, -0.25f, 0.78f, 0f)
            lineToRelative(2.96f, 3.7f)
            curveToRelative(0.26f, 0.33f, 0.03f, 0.81f, -0.39f, 0.81f)
            lineTo(9.0f, 16.0f)
            curveToRelative(-0.41f, 0f, -0.65f, -0.47f, -0.4f, -0.8f)
            lineToRelative(2f, -2.67f)
            curveToRelative(0.2f, -0.26f, 0.6f, -0.26f, 0.8f, 0f)
            close()
            moveTo(2f, 7.0f)
            verticalLineToRelative(13.0f)
            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
            horizontalLineToRelative(13.0f)
            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            lineTo(5.0f, 20.0f)
            curveToRelative(-0.55f, 0f, -1.0f, -0.45f, -1.0f, -1.0f)
            lineTo(4.0f, 7.0f)
            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
            reflectiveCurveToRelative(-1.0f, 0.45f, -1.0f, 1f)
            close()
        }
    }.also { _photoLibrary = it }

private var _route: ImageVector? = null
val Icons.Rounded.Route: ImageVector
    get() = _route ?: roundedIcon("Rounded.Route") {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f
        ) {
            moveTo(19.0f, 15.18f)
            verticalLineTo(7.0f)
            curveToRelative(0f, -2.21f, -1.79f, -4.0f, -4.0f, -4.0f)
            reflectiveCurveToRelative(-4.0f, 1.79f, -4.0f, 4.0f)
            verticalLineToRelative(10.0f)
            curveToRelative(0f, 1.1f, -0.9f, 2f, -2.0f, 2f)
            reflectiveCurveToRelative(-2.0f, -0.9f, -2.0f, -2.0f)
            verticalLineTo(8.82f)
            curveTo(8.16f, 8.4f, 9.0f, 7.3f, 9.0f, 6.0f)
            curveToRelative(0f, -1.66f, -1.34f, -3.0f, -3.0f, -3.0f)
            reflectiveCurveTo(3.0f, 4.34f, 3.0f, 6.0f)
            curveToRelative(0f, 1.3f, 0.84f, 2.4f, 2f, 2.82f)
            verticalLineTo(17.0f)
            curveToRelative(0f, 2.21f, 1.79f, 4.0f, 4.0f, 4.0f)
            reflectiveCurveToRelative(4.0f, -1.79f, 4.0f, -4.0f)
            verticalLineTo(7.0f)
            curveToRelative(0f, -1.1f, 0.9f, -2.0f, 2f, -2.0f)
            reflectiveCurveToRelative(2f, 0.9f, 2f, 2f)
            verticalLineToRelative(8.18f)
            curveToRelative(-1.16f, 0.41f, -2.0f, 1.51f, -2.0f, 2.82f)
            curveToRelative(0f, 1.66f, 1.34f, 3.0f, 3.0f, 3.0f)
            reflectiveCurveToRelative(3.0f, -1.34f, 3.0f, -3.0f)
            curveTo(21.0f, 16.7f, 20.16f, 15.6f, 19.0f, 15.18f)
            close()
        }
    }.also { _route = it }

private var _tune: ImageVector? = null
val Icons.Rounded.Tune: ImageVector
    get() = _tune ?: roundedIcon("Rounded.Tune") {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f
        ) {
            moveTo(3.0f, 18.0f)
            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
            horizontalLineToRelative(5.0f)
            verticalLineToRelative(-2.0f)
            lineTo(4.0f, 17.0f)
            curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
            close()
            moveTo(3.0f, 6.0f)
            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
            horizontalLineToRelative(9.0f)
            lineTo(13.0f, 5.0f)
            lineTo(4.0f, 5.0f)
            curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
            close()
            moveTo(13.0f, 20.0f)
            verticalLineToRelative(-1.0f)
            horizontalLineToRelative(7.0f)
            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            horizontalLineToRelative(-7.0f)
            verticalLineToRelative(-1.0f)
            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
            reflectiveCurveToRelative(-1.0f, 0.45f, -1.0f, 1f)
            verticalLineToRelative(4.0f)
            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
            reflectiveCurveToRelative(1f, -0.45f, 1f, -1.0f)
            close()
            moveTo(7.0f, 10.0f)
            verticalLineToRelative(1f)
            lineTo(4.0f, 11.0f)
            curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
            reflectiveCurveToRelative(0.45f, 1f, 1f, 1f)
            horizontalLineToRelative(3.0f)
            verticalLineToRelative(1f)
            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
            reflectiveCurveToRelative(1f, -0.45f, 1f, -1.0f)
            verticalLineToRelative(-4.0f)
            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
            reflectiveCurveToRelative(-1.0f, 0.45f, -1.0f, 1f)
            close()
            moveTo(21.0f, 12.0f)
            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
            horizontalLineToRelative(-9.0f)
            verticalLineToRelative(2f)
            horizontalLineToRelative(9.0f)
            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
            close()
            moveTo(16.0f, 9.0f)
            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
            lineTo(17.0f, 7.0f)
            horizontalLineToRelative(3.0f)
            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            horizontalLineToRelative(-3.0f)
            lineTo(17.0f, 4.0f)
            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
            reflectiveCurveToRelative(-1.0f, 0.45f, -1.0f, 1f)
            verticalLineToRelative(4.0f)
            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
            close()
        }
    }.also { _tune = it }

private var _fileDownload: ImageVector? = null
val Icons.Rounded.FileDownload: ImageVector
    get() = _fileDownload ?: roundedIcon("Rounded.FileDownload") {
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.NonZero,
            strokeLineCap = StrokeCap.Butt,
            strokeLineJoin = StrokeJoin.Bevel,
            strokeLineMiter = 1f
        ) {
            moveTo(16.59f, 9.0f)
            horizontalLineTo(15.0f)
            verticalLineTo(4.0f)
            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
            horizontalLineToRelative(-4.0f)
            curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1.0f)
            verticalLineToRelative(5.0f)
            horizontalLineTo(7.41f)
            curveToRelative(-0.89f, 0f, -1.34f, 1.08f, -0.71f, 1.71f)
            lineToRelative(4.59f, 4.59f)
            curveToRelative(0.39f, 0.39f, 1.02f, 0.39f, 1.41f, 0f)
            lineToRelative(4.59f, -4.59f)
            curveToRelative(0.63f, -0.63f, 0.19f, -1.71f, -0.7f, -1.71f)
            close()
            moveTo(5.0f, 19.0f)
            curveToRelative(0f, 0.55f, 0.45f, 1.0f, 1.0f, 1.0f)
            horizontalLineToRelative(12.0f)
            curveToRelative(0.55f, 0f, 1.0f, -0.45f, 1.0f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            horizontalLineTo(6.0f)
            curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1.0f)
            close()
        }
    }.also { _fileDownload = it }
