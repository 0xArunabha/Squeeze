package dev.squeeze.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object AppIcons {
    object Rounded {
        private var _addPhotoAlternate: ImageVector? = null
        val AddPhotoAlternate: ImageVector
            get() {
                _addPhotoAlternate?.let { return it }
                return ImageVector.Builder(
                    name = "AddPhotoAlternate",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(21.02f, 5.0f)
                        horizontalLineTo(19.0f)
                        verticalLineTo(2.98f)
                        curveToRelative(0f, -0.54f, -0.44f, -0.98f, -0.98f, -0.98f)
                        horizontalLineToRelative(-0.03f)
                        curveToRelative(-0.55f, 0f, -0.99f, 0.44f, -0.99f, 0.98f)
                        verticalLineTo(5.0f)
                        horizontalLineToRelative(-2.01f)
                        curveToRelative(-0.54f, 0f, -0.98f, 0.44f, -0.99f, 0.98f)
                        verticalLineToRelative(0.03f)
                        curveToRelative(0f, 0.55f, 0.44f, 0.99f, 0.99f, 0.99f)
                        horizontalLineTo(17.0f)
                        verticalLineToRelative(2.01f)
                        curveToRelative(0f, 0.54f, 0.44f, 0.99f, 0.99f, 0.98f)
                        horizontalLineToRelative(0.03f)
                        curveToRelative(0.54f, 0f, 0.98f, -0.44f, 0.98f, -0.98f)
                        verticalLineTo(7.0f)
                        horizontalLineToRelative(2.02f)
                        curveToRelative(0.54f, 0f, 0.98f, -0.44f, 0.98f, -0.98f)
                        verticalLineToRelative(-0.04f)
                        curveToRelative(0f, -0.54f, -0.44f, -0.98f, -0.98f, -0.98f)
                        close()
                        moveTo(16.0f, 9.01f)
                        verticalLineTo(8.0f)
                        horizontalLineToRelative(-1.01f)
                        curveToRelative(-0.53f, 0f, -1.03f, -0.21f, -1.41f, -0.58f)
                        curveToRelative(-0.37f, -0.38f, -0.58f, -0.88f, -0.58f, -1.44f)
                        curveToRelative(0f, -0.36f, 0.1f, -0.69f, 0.27f, -0.98f)
                        horizontalLineTo(5.0f)
                        curveToRelative(-1.1f, 0f, -2.0f, 0.9f, -2.0f, 2f)
                        verticalLineToRelative(12.0f)
                        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                        horizontalLineToRelative(12.0f)
                        curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
                        verticalLineToRelative(-8.28f)
                        curveToRelative(-0.3f, 0.17f, -0.64f, 0.28f, -1.02f, 0.28f)
                        curveToRelative(-1.09f, -0.01f, -1.98f, -0.9f, -1.98f, -1.99f)
                        close()
                        moveTo(15.96f, 19.0f)
                        horizontalLineTo(6.0f)
                        curveToRelative(-0.41f, 0f, -0.65f, -0.47f, -0.4f, -0.8f)
                        lineToRelative(1.98f, -2.63f)
                        curveToRelative(0.21f, -0.28f, 0.62f, -0.26f, 0.82f, 0.02f)
                        lineTo(10.0f, 18.0f)
                        lineToRelative(2.61f, -3.48f)
                        curveToRelative(0.2f, -0.26f, 0.59f, -0.27f, 0.79f, -0.01f)
                        lineToRelative(2.95f, 3.68f)
                        curveToRelative(0.26f, 0.33f, 0.03f, 0.81f, -0.39f, 0.81f)
                        close()
                    }
                }.build().also { _addPhotoAlternate = it }
            }

        private var _autoAwesome: ImageVector? = null
        val AutoAwesome: ImageVector
            get() {
                _autoAwesome?.let { return it }
                return ImageVector.Builder(
                    name = "AutoAwesome",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(19.46f, 8.0f)
                        lineToRelative(0.79f, -1.75f)
                        lineTo(22.0f, 5.46f)
                        curveToRelative(0.39f, -0.18f, 0.39f, -0.73f, 0f, -0.91f)
                        lineToRelative(-1.75f, -0.79f)
                        lineTo(19.46f, 2f)
                        curveToRelative(-0.18f, -0.39f, -0.73f, -0.39f, -0.91f, 0f)
                        lineToRelative(-0.79f, 1.75f)
                        lineTo(16.0f, 4.54f)
                        curveToRelative(-0.39f, 0.18f, -0.39f, 0.73f, 0f, 0.91f)
                        lineToRelative(1.75f, 0.79f)
                        lineTo(18.54f, 8.0f)
                        curveTo(18.72f, 8.39f, 19.28f, 8.39f, 19.46f, 8.0f)
                        close()
                        moveTo(11.5f, 9.5f)
                        lineTo(9.91f, 6.0f)
                        curveTo(9.56f, 5.22f, 8.44f, 5.22f, 8.09f, 6.0f)
                        lineTo(6.5f, 9.5f)
                        lineTo(3.0f, 11.09f)
                        curveToRelative(-0.78f, 0.36f, -0.78f, 1.47f, 0f, 1.82f)
                        lineToRelative(3.5f, 1.59f)
                        lineTo(8.09f, 18.0f)
                        curveToRelative(0.36f, 0.78f, 1.47f, 0.78f, 1.82f, 0f)
                        lineToRelative(1.59f, -3.5f)
                        lineToRelative(3.5f, -1.59f)
                        curveToRelative(0.78f, -0.36f, 0.78f, -1.47f, 0f, -1.82f)
                        lineTo(11.5f, 9.5f)
                        close()
                        moveTo(18.54f, 16.0f)
                        lineToRelative(-0.79f, 1.75f)
                        lineTo(16.0f, 18.54f)
                        curveToRelative(-0.39f, 0.18f, -0.39f, 0.73f, 0f, 0.91f)
                        lineToRelative(1.75f, 0.79f)
                        lineTo(18.54f, 22.0f)
                        curveToRelative(0.18f, 0.39f, 0.73f, 0.39f, 0.91f, 0f)
                        lineToRelative(0.79f, -1.75f)
                        lineTo(22.0f, 19.46f)
                        curveToRelative(0.39f, -0.18f, 0.39f, -0.73f, 0f, -0.91f)
                        lineToRelative(-1.75f, -0.79f)
                        lineTo(19.46f, 16.0f)
                        curveTo(19.28f, 15.61f, 18.72f, 15.61f, 18.54f, 16.0f)
                        close()
                    }
                }.build().also { _autoAwesome = it }
            }

        private var _autoFixHigh: ImageVector? = null
        val AutoFixHigh: ImageVector
            get() {
                _autoFixHigh?.let { return it }
                return ImageVector.Builder(
                    name = "AutoFixHigh",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(20.45f, 6.0f)
                        lineToRelative(0.49f, -1.06f)
                        lineTo(22.0f, 4.45f)
                        curveToRelative(0.39f, -0.18f, 0.39f, -0.73f, 0f, -0.91f)
                        lineToRelative(-1.06f, -0.49f)
                        lineTo(20.45f, 2f)
                        curveToRelative(-0.18f, -0.39f, -0.73f, -0.39f, -0.91f, 0f)
                        lineToRelative(-0.49f, 1.06f)
                        lineTo(18.0f, 3.55f)
                        curveToRelative(-0.39f, 0.18f, -0.39f, 0.73f, 0f, 0.91f)
                        lineToRelative(1.06f, 0.49f)
                        lineTo(19.55f, 6.0f)
                        curveTo(19.72f, 6.39f, 20.28f, 6.39f, 20.45f, 6.0f)
                        close()
                    }
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(8.95f, 6.0f)
                        lineToRelative(0.49f, -1.06f)
                        lineToRelative(1.06f, -0.49f)
                        curveToRelative(0.39f, -0.18f, 0.39f, -0.73f, 0f, -0.91f)
                        lineTo(9.44f, 3.06f)
                        lineTo(8.95f, 2f)
                        curveTo(8.78f, 1.61f, 8.22f, 1.61f, 8.05f, 2f)
                        lineTo(7.56f, 3.06f)
                        lineTo(6.5f, 3.55f)
                        curveToRelative(-0.39f, 0.18f, -0.39f, 0.73f, 0f, 0.91f)
                        lineToRelative(1.06f, 0.49f)
                        lineTo(8.05f, 6.0f)
                        curveTo(8.22f, 6.39f, 8.78f, 6.39f, 8.95f, 6.0f)
                        close()
                    }
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(19.55f, 13.5f)
                        lineToRelative(-0.49f, 1.06f)
                        lineTo(18.0f, 15.05f)
                        curveToRelative(-0.39f, 0.18f, -0.39f, 0.73f, 0f, 0.91f)
                        lineToRelative(1.06f, 0.49f)
                        lineToRelative(0.49f, 1.06f)
                        curveToRelative(0.18f, 0.39f, 0.73f, 0.39f, 0.91f, 0f)
                        lineToRelative(0.49f, -1.06f)
                        lineTo(22.0f, 15.95f)
                        curveToRelative(0.39f, -0.18f, 0.39f, -0.73f, 0f, -0.91f)
                        lineToRelative(-1.06f, -0.49f)
                        lineToRelative(-0.49f, -1.06f)
                        curveTo(20.28f, 13.11f, 19.72f, 13.11f, 19.55f, 13.5f)
                        close()
                    }
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(17.71f, 9.12f)
                        lineToRelative(-2.83f, -2.83f)
                        curveToRelative(-0.39f, -0.39f, -1.02f, -0.39f, -1.41f, 0f)
                        lineTo(2.29f, 17.46f)
                        curveToRelative(-0.39f, 0.39f, -0.39f, 1.02f, 0f, 1.41f)
                        lineToRelative(2.83f, 2.83f)
                        curveToRelative(0.39f, 0.39f, 1.02f, 0.39f, 1.41f, 0f)
                        lineToRelative(11.17f, -11.17f)
                        curveTo(18.1f, 10.15f, 18.1f, 9.51f, 17.71f, 9.12f)
                        close()
                        moveTo(14.21f, 11.21f)
                        lineToRelative(-1.41f, -1.41f)
                        lineToRelative(1.38f, -1.38f)
                        lineToRelative(1.41f, 1.41f)
                        lineTo(14.21f, 11.21f)
                        close()
                    }
                }.build().also { _autoFixHigh = it }
            }

        private var _cameraAlt: ImageVector? = null
        val CameraAlt: ImageVector
            get() {
                _cameraAlt?.let { return it }
                return ImageVector.Builder(
                    name = "CameraAlt",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(12.0f, 12.0f)
                        moveToRelative(-3.0f, 0f)
                        arcToRelative(3.0f, 3.0f, 0f, true, true, 6.0f, 0f)
                        arcToRelative(3.0f, 3.0f, 0f, true, true, -6.0f, 0f)
                    }
                    path(fill = SolidColor(Color.Black)) {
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
                }.build().also { _cameraAlt = it }
            }

        private var _chevronRight: ImageVector? = null
        val ChevronRight: ImageVector
            get() {
                _chevronRight?.let { return it }
                return ImageVector.Builder(
                    name = "ChevronRight",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(9.29f, 6.71f)
                        curveToRelative(-0.39f, 0.39f, -0.39f, 1.02f, 0f, 1.41f)
                        lineTo(13.17f, 12.0f)
                        lineToRelative(-3.88f, 3.88f)
                        curveToRelative(-0.39f, 0.39f, -0.39f, 1.02f, 0f, 1.41f)
                        curveToRelative(0.39f, 0.39f, 1.02f, 0.39f, 1.41f, 0f)
                        lineToRelative(4.59f, -4.59f)
                        curveToRelative(0.39f, -0.39f, 0.39f, -1.02f, 0f, -1.41f)
                        lineTo(10.7f, 6.7f)
                        curveToRelative(-0.38f, -0.38f, -1.02f, -0.38f, -1.41f, 0.01f)
                        close()
                    }
                }.build().also { _chevronRight = it }
            }

        private var _compress: ImageVector? = null
        val Compress: ImageVector
            get() {
                _compress?.let { return it }
                return ImageVector.Builder(
                    name = "Compress",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(4.0f, 10.0f)
                        lineTo(4.0f, 10.0f)
                        curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                        horizontalLineToRelative(14.0f)
                        curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                        verticalLineToRelative(0f)
                        curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                        horizontalLineTo(5.0f)
                        curveTo(4.45f, 9.0f, 4.0f, 9.45f, 4.0f, 10.0f)
                        close()
                    }
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(14.79f, 4.0f)
                        horizontalLineTo(13.0f)
                        verticalLineTo(2f)
                        curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                        horizontalLineToRelative(0f)
                        curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                        verticalLineToRelative(2f)
                        horizontalLineTo(9.21f)
                        curveTo(8.76f, 4.0f, 8.54f, 4.54f, 8.85f, 4.85f)
                        lineToRelative(2.79f, 2.79f)
                        curveToRelative(0.2f, 0.2f, 0.51f, 0.2f, 0.71f, 0f)
                        lineToRelative(2.79f, -2.79f)
                        curveTo(15.46f, 4.54f, 15.24f, 4.0f, 14.79f, 4.0f)
                        close()
                    }
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(9.21f, 19.0f)
                        horizontalLineTo(11.0f)
                        verticalLineToRelative(2f)
                        curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                        horizontalLineToRelative(0f)
                        curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                        verticalLineToRelative(-2.0f)
                        horizontalLineToRelative(1.79f)
                        curveToRelative(0.45f, 0f, 0.67f, -0.54f, 0.35f, -0.85f)
                        lineToRelative(-2.79f, -2.79f)
                        curveToRelative(-0.2f, -0.2f, -0.51f, -0.2f, -0.71f, 0f)
                        lineToRelative(-2.79f, 2.79f)
                        curveTo(8.54f, 18.46f, 8.76f, 19.0f, 9.21f, 19.0f)
                        close()
                    }
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(5.0f, 14.0f)
                        horizontalLineToRelative(14.0f)
                        curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                        verticalLineToRelative(0f)
                        curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                        horizontalLineTo(5.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                        verticalLineToRelative(0f)
                        curveTo(4.0f, 13.55f, 4.45f, 14.0f, 5.0f, 14.0f)
                        close()
                    }
                }.build().also { _compress = it }
            }

        private var _contentCopy: ImageVector? = null
        val ContentCopy: ImageVector
            get() {
                _contentCopy?.let { return it }
                return ImageVector.Builder(
                    name = "ContentCopy",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(15.0f, 20.0f)
                        horizontalLineTo(5.0f)
                        verticalLineTo(7.0f)
                        curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                        horizontalLineToRelative(0f)
                        curveTo(3.45f, 6.0f, 3.0f, 6.45f, 3.0f, 7.0f)
                        verticalLineToRelative(13.0f)
                        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                        horizontalLineToRelative(10.0f)
                        curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                        verticalLineToRelative(0f)
                        curveTo(16.0f, 20.45f, 15.55f, 20.0f, 15.0f, 20.0f)
                        close()
                        moveTo(20.0f, 16.0f)
                        verticalLineTo(4.0f)
                        curveToRelative(0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
                        horizontalLineTo(9.0f)
                        curveTo(7.9f, 2f, 7.0f, 2.9f, 7.0f, 4.0f)
                        verticalLineToRelative(12.0f)
                        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                        horizontalLineToRelative(9.0f)
                        curveTo(19.1f, 18.0f, 20.0f, 17.1f, 20.0f, 16.0f)
                        close()
                        moveTo(18.0f, 16.0f)
                        horizontalLineTo(9.0f)
                        verticalLineTo(4.0f)
                        horizontalLineToRelative(9.0f)
                        verticalLineTo(16.0f)
                        close()
                    }
                }.build().also { _contentCopy = it }
            }

        private var _cropRotate: ImageVector? = null
        val CropRotate: ImageVector
            get() {
                _cropRotate?.let { return it }
                return ImageVector.Builder(
                    name = "CropRotate",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(16.0f, 9.0f)
                        verticalLineToRelative(5.0f)
                        horizontalLineToRelative(2f)
                        lineTo(18.0f, 8.0f)
                        curveToRelative(0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
                        horizontalLineToRelative(-6.0f)
                        verticalLineToRelative(2f)
                        horizontalLineToRelative(5.0f)
                        curveToRelative(0.55f, 0f, 1f, 0.45f, 1f, 1f)
                        close()
                        moveTo(19.0f, 16.0f)
                        lineTo(9.0f, 16.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, -0.45f, -1.0f, -1.0f)
                        lineTo(8.0f, 5.0f)
                        curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                        reflectiveCurveToRelative(-1.0f, 0.45f, -1.0f, 1f)
                        verticalLineToRelative(1f)
                        lineTo(5.0f, 6.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                        reflectiveCurveToRelative(0.45f, 1f, 1f, 1f)
                        horizontalLineToRelative(1f)
                        verticalLineToRelative(8.0f)
                        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                        horizontalLineToRelative(8.0f)
                        verticalLineToRelative(1f)
                        curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                        reflectiveCurveToRelative(1f, -0.45f, 1f, -1.0f)
                        verticalLineToRelative(-1.0f)
                        horizontalLineToRelative(1f)
                        curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                        reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
                        close()
                        moveTo(17.66f, 1.4f)
                        curveTo(15.99f, 0.51f, 13.83f, -0.11f, 11.39f, 0.04f)
                        lineToRelative(3.81f, 3.81f)
                        lineToRelative(1.33f, -1.33f)
                        curveToRelative(3.09f, 1.46f, 5.34f, 4.37f, 5.89f, 7.86f)
                        curveToRelative(0.06f, 0.41f, 0.44f, 0.69f, 0.86f, 0.62f)
                        curveToRelative(0.41f, -0.06f, 0.69f, -0.45f, 0.62f, -0.86f)
                        curveToRelative(-0.6f, -3.8f, -2.96f, -7.0f, -6.24f, -8.74f)
                        close()
                        moveTo(7.47f, 21.49f)
                        curveToRelative(-3.09f, -1.46f, -5.34f, -4.37f, -5.89f, -7.86f)
                        curveToRelative(-0.06f, -0.41f, -0.44f, -0.69f, -0.86f, -0.62f)
                        curveToRelative(-0.41f, 0.06f, -0.69f, 0.45f, -0.62f, 0.86f)
                        curveToRelative(0.6f, 3.81f, 2.96f, 7.01f, 6.24f, 8.75f)
                        curveToRelative(1.67f, 0.89f, 3.83f, 1.51f, 6.27f, 1.36f)
                        lineTo(8.8f, 20.16f)
                        lineToRelative(-1.33f, 1.33f)
                        close()
                    }
                }.build().also { _cropRotate = it }
            }

        private var _deleteOutline: ImageVector? = null
        val DeleteOutline: ImageVector
            get() {
                _deleteOutline?.let { return it }
                return ImageVector.Builder(
                    name = "DeleteOutline",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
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
                }.build().also { _deleteOutline = it }
            }

        private var _deleteSweep: ImageVector? = null
        val DeleteSweep: ImageVector
            get() {
                _deleteSweep?.let { return it }
                return ImageVector.Builder(
                    name = "DeleteSweep",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(16.0f, 16.0f)
                        horizontalLineToRelative(2f)
                        curveToRelative(0.55f, 0f, 1f, 0.45f, 1f, 1f)
                        reflectiveCurveToRelative(-0.45f, 1f, -1.0f, 1f)
                        horizontalLineToRelative(-2.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, -0.45f, -1.0f, -1.0f)
                        reflectiveCurveToRelative(0.45f, -1.0f, 1f, -1.0f)
                        close()
                        moveTo(16.0f, 8.0f)
                        horizontalLineToRelative(5.0f)
                        curveToRelative(0.55f, 0f, 1f, 0.45f, 1f, 1f)
                        reflectiveCurveToRelative(-0.45f, 1f, -1.0f, 1f)
                        horizontalLineToRelative(-5.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, -0.45f, -1.0f, -1.0f)
                        reflectiveCurveToRelative(0.45f, -1.0f, 1f, -1.0f)
                        close()
                        moveTo(16.0f, 12.0f)
                        horizontalLineToRelative(4.0f)
                        curveToRelative(0.55f, 0f, 1f, 0.45f, 1f, 1f)
                        reflectiveCurveToRelative(-0.45f, 1f, -1.0f, 1f)
                        horizontalLineToRelative(-4.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, -0.45f, -1.0f, -1.0f)
                        reflectiveCurveToRelative(0.45f, -1.0f, 1f, -1.0f)
                        close()
                        moveTo(3.0f, 18.0f)
                        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                        horizontalLineToRelative(6.0f)
                        curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
                        lineTo(13.0f, 8.0f)
                        lineTo(3.0f, 8.0f)
                        verticalLineToRelative(10.0f)
                        close()
                        moveTo(13.0f, 5.0f)
                        horizontalLineToRelative(-2.0f)
                        lineToRelative(-0.71f, -0.71f)
                        curveToRelative(-0.18f, -0.18f, -0.44f, -0.29f, -0.7f, -0.29f)
                        lineTo(6.41f, 4.0f)
                        curveToRelative(-0.26f, 0f, -0.52f, 0.11f, -0.7f, 0.29f)
                        lineTo(5.0f, 5.0f)
                        lineTo(3.0f, 5.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                        reflectiveCurveToRelative(0.45f, 1f, 1f, 1f)
                        horizontalLineToRelative(10.0f)
                        curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                        reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
                        close()
                    }
                }.build().also { _deleteSweep = it }
            }

        private var _description: ImageVector? = null
        val Description: ImageVector
            get() {
                _description?.let { return it }
                return ImageVector.Builder(
                    name = "Description",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(14.59f, 2.59f)
                        curveToRelative(-0.38f, -0.38f, -0.89f, -0.59f, -1.42f, -0.59f)
                        lineTo(6.0f, 2f)
                        curveToRelative(-1.1f, 0f, -2.0f, 0.9f, -2.0f, 2f)
                        verticalLineToRelative(16.0f)
                        curveToRelative(0f, 1.1f, 0.89f, 2f, 1.99f, 2f)
                        lineTo(18.0f, 22.0f)
                        curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
                        lineTo(20.0f, 8.83f)
                        curveToRelative(0f, -0.53f, -0.21f, -1.04f, -0.59f, -1.41f)
                        lineToRelative(-4.82f, -4.83f)
                        close()
                        moveTo(15.0f, 18.0f)
                        lineTo(9.0f, 18.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, -0.45f, -1.0f, -1.0f)
                        reflectiveCurveToRelative(0.45f, -1.0f, 1f, -1.0f)
                        horizontalLineToRelative(6.0f)
                        curveToRelative(0.55f, 0f, 1f, 0.45f, 1f, 1f)
                        reflectiveCurveToRelative(-0.45f, 1f, -1.0f, 1f)
                        close()
                        moveTo(15.0f, 14.0f)
                        lineTo(9.0f, 14.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, -0.45f, -1.0f, -1.0f)
                        reflectiveCurveToRelative(0.45f, -1.0f, 1f, -1.0f)
                        horizontalLineToRelative(6.0f)
                        curveToRelative(0.55f, 0f, 1f, 0.45f, 1f, 1f)
                        reflectiveCurveToRelative(-0.45f, 1f, -1.0f, 1f)
                        close()
                        moveTo(13.0f, 8.0f)
                        lineTo(13.0f, 3.5f)
                        lineTo(18.5f, 9.0f)
                        lineTo(14.0f, 9.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, -0.45f, -1.0f, -1.0f)
                        close()
                    }
                }.build().also { _description = it }
            }

        private var _documentScanner: ImageVector? = null
        val DocumentScanner: ImageVector
            get() {
                _documentScanner?.let { return it }
                return ImageVector.Builder(
                    name = "DocumentScanner",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(3.0f, 6.0f)
                        curveTo(2.45f, 6.0f, 2f, 5.55f, 2f, 5.0f)
                        verticalLineTo(2f)
                        curveToRelative(0f, -0.55f, 0.45f, -1.0f, 1f, -1.0f)
                        horizontalLineToRelative(3.0f)
                        curveToRelative(0.55f, 0f, 1f, 0.45f, 1f, 1f)
                        reflectiveCurveTo(6.55f, 3.0f, 6.0f, 3.0f)
                        horizontalLineTo(4.0f)
                        verticalLineToRelative(2f)
                        curveTo(4.0f, 5.55f, 3.55f, 6.0f, 3.0f, 6.0f)
                        close()
                        moveTo(17.0f, 2f)
                        curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                        horizontalLineToRelative(2f)
                        verticalLineToRelative(2f)
                        curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                        reflectiveCurveToRelative(1f, -0.45f, 1f, -1.0f)
                        verticalLineTo(2f)
                        curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                        horizontalLineToRelative(-3.0f)
                        curveTo(17.45f, 1f, 17.0f, 1.45f, 17.0f, 2f)
                        close()
                        moveTo(3.0f, 18.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                        verticalLineToRelative(3.0f)
                        curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                        horizontalLineToRelative(3.0f)
                        curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                        curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                        horizontalLineTo(4.0f)
                        verticalLineToRelative(-2.0f)
                        curveTo(4.0f, 18.45f, 3.55f, 18.0f, 3.0f, 18.0f)
                        close()
                        moveTo(17.0f, 22.0f)
                        curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                        horizontalLineToRelative(3.0f)
                        curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                        verticalLineToRelative(-3.0f)
                        curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                        reflectiveCurveToRelative(-1.0f, 0.45f, -1.0f, 1f)
                        verticalLineToRelative(2f)
                        horizontalLineToRelative(-2.0f)
                        curveTo(17.45f, 21.0f, 17.0f, 21.45f, 17.0f, 22.0f)
                        close()
                        moveTo(19.0f, 18.0f)
                        curveToRelative(0f, 1.1f, -0.9f, 2f, -2.0f, 2f)
                        horizontalLineTo(7.0f)
                        curveToRelative(-1.1f, 0f, -2.0f, -0.9f, -2.0f, -2.0f)
                        verticalLineTo(6.0f)
                        curveToRelative(0f, -1.1f, 0.9f, -2.0f, 2f, -2.0f)
                        horizontalLineToRelative(10.0f)
                        curveToRelative(1.1f, 0f, 2f, 0.9f, 2f, 2f)
                        verticalLineTo(18.0f)
                        close()
                        moveTo(9.0f, 9.0f)
                        curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                        horizontalLineToRelative(4.0f)
                        curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                        curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                        horizontalLineToRelative(-4.0f)
                        curveTo(9.45f, 8.0f, 9.0f, 8.45f, 9.0f, 9.0f)
                        close()
                        moveTo(9.0f, 12.0f)
                        curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                        horizontalLineToRelative(4.0f)
                        curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                        curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                        horizontalLineToRelative(-4.0f)
                        curveTo(9.45f, 11.0f, 9.0f, 11.45f, 9.0f, 12.0f)
                        close()
                        moveTo(9.0f, 15.0f)
                        curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                        horizontalLineToRelative(4.0f)
                        curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                        curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                        horizontalLineToRelative(-4.0f)
                        curveTo(9.45f, 14.0f, 9.0f, 14.45f, 9.0f, 15.0f)
                        close()
                    }
                }.build().also { _documentScanner = it }
            }

        private var _download: ImageVector? = null
        val Download: ImageVector
            get() {
                _download?.let { return it }
                return ImageVector.Builder(
                    name = "Download",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(16.59f, 9.0f)
                        horizontalLineTo(15.0f)
                        verticalLineTo(4.0f)
                        curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                        horizontalLineToRelative(-4.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                        verticalLineToRelative(5.0f)
                        horizontalLineTo(7.41f)
                        curveToRelative(-0.89f, 0f, -1.34f, 1.08f, -0.71f, 1.71f)
                        lineToRelative(4.59f, 4.59f)
                        curveToRelative(0.39f, 0.39f, 1.02f, 0.39f, 1.41f, 0f)
                        lineToRelative(4.59f, -4.59f)
                        curveToRelative(0.63f, -0.63f, 0.19f, -1.71f, -0.7f, -1.71f)
                        close()
                        moveTo(5.0f, 19.0f)
                        curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                        horizontalLineToRelative(12.0f)
                        curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                        reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
                        horizontalLineTo(6.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                        close()
                    }
                }.build().also { _download = it }
            }

        private var _dragHandle: ImageVector? = null
        val DragHandle: ImageVector
            get() {
                _dragHandle?.let { return it }
                return ImageVector.Builder(
                    name = "DragHandle",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(19.0f, 9.0f)
                        horizontalLineTo(5.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                        reflectiveCurveToRelative(0.45f, 1f, 1f, 1f)
                        horizontalLineToRelative(14.0f)
                        curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                        reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
                        close()
                        moveTo(5.0f, 15.0f)
                        horizontalLineToRelative(14.0f)
                        curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                        reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
                        horizontalLineTo(5.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                        reflectiveCurveToRelative(0.45f, 1f, 1f, 1f)
                        close()
                    }
                }.build().also { _dragHandle = it }
            }

        private var _draw: ImageVector? = null
        val Draw: ImageVector
            get() {
                _draw?.let { return it }
                return ImageVector.Builder(
                    name = "Draw",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(18.85f, 10.39f)
                        lineToRelative(1.06f, -1.06f)
                        curveToRelative(0.78f, -0.78f, 0.78f, -2.05f, 0f, -2.83f)
                        lineTo(18.5f, 5.09f)
                        curveToRelative(-0.78f, -0.78f, -2.05f, -0.78f, -2.83f, 0f)
                        lineToRelative(-1.06f, 1.06f)
                        lineTo(18.85f, 10.39f)
                        close()
                        moveTo(13.19f, 7.56f)
                        lineToRelative(-9.05f, 9.05f)
                        curveTo(4.05f, 16.7f, 4.0f, 16.83f, 4.0f, 16.96f)
                        verticalLineToRelative(3.54f)
                        curveTo(4.0f, 20.78f, 4.22f, 21.0f, 4.5f, 21.0f)
                        horizontalLineToRelative(3.54f)
                        curveToRelative(0.13f, 0f, 0.26f, -0.05f, 0.35f, -0.15f)
                        lineToRelative(9.05f, -9.05f)
                        lineTo(13.19f, 7.56f)
                        close()
                        moveTo(19.0f, 17.5f)
                        curveToRelative(0f, 2.19f, -2.54f, 3.5f, -5.0f, 3.5f)
                        curveToRelative(-0.55f, 0f, -1.0f, -0.45f, -1.0f, -1.0f)
                        reflectiveCurveToRelative(0.45f, -1.0f, 1f, -1.0f)
                        curveToRelative(1.54f, 0f, 3.0f, -0.73f, 3.0f, -1.5f)
                        curveToRelative(0f, -0.47f, -0.48f, -0.87f, -1.23f, -1.2f)
                        lineToRelative(1.48f, -1.48f)
                        curveTo(18.32f, 15.45f, 19.0f, 16.29f, 19.0f, 17.5f)
                        close()
                        moveTo(4.58f, 13.35f)
                        curveTo(3.61f, 12.79f, 3.0f, 12.06f, 3.0f, 11.0f)
                        curveToRelative(0f, -1.8f, 1.89f, -2.63f, 3.56f, -3.36f)
                        curveTo(7.59f, 7.18f, 9.0f, 6.56f, 9.0f, 6.0f)
                        curveToRelative(0f, -0.41f, -0.78f, -1.0f, -2.0f, -1.0f)
                        curveTo(5.74f, 5.0f, 5.2f, 5.61f, 5.17f, 5.64f)
                        curveTo(4.82f, 6.05f, 4.19f, 6.1f, 3.77f, 5.76f)
                        curveTo(3.36f, 5.42f, 3.28f, 4.81f, 3.62f, 4.38f)
                        curveTo(3.73f, 4.24f, 4.76f, 3.0f, 7.0f, 3.0f)
                        curveToRelative(2.24f, 0f, 4.0f, 1.32f, 4.0f, 3.0f)
                        curveToRelative(0f, 1.87f, -1.93f, 2.72f, -3.64f, 3.47f)
                        curveTo(6.42f, 9.88f, 5.0f, 10.5f, 5.0f, 11.0f)
                        curveToRelative(0f, 0.31f, 0.43f, 0.6f, 1.07f, 0.86f)
                        lineTo(4.58f, 13.35f)
                        close()
                    }
                }.build().also { _draw = it }
            }

        private var _flashOff: ImageVector? = null
        val FlashOff: ImageVector
            get() {
                _flashOff?.let { return it }
                return ImageVector.Builder(
                    name = "FlashOff",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(16.12f, 11.5f)
                        curveToRelative(0.39f, -0.67f, -0.09f, -1.5f, -0.86f, -1.5f)
                        horizontalLineToRelative(-1.87f)
                        lineToRelative(2.28f, 2.28f)
                        lineToRelative(0.45f, -0.78f)
                        close()
                        moveTo(16.28f, 3.45f)
                        curveToRelative(0.33f, -0.67f, -0.15f, -1.45f, -0.9f, -1.45f)
                        lineTo(8.0f, 2f)
                        curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                        verticalLineToRelative(0.61f)
                        lineToRelative(6.13f, 6.13f)
                        lineToRelative(3.15f, -6.29f)
                        close()
                        moveTo(18.44f, 17.88f)
                        lineTo(4.12f, 3.56f)
                        curveToRelative(-0.39f, -0.39f, -1.02f, -0.39f, -1.41f, 0f)
                        curveToRelative(-0.39f, 0.39f, -0.39f, 1.02f, 0f, 1.41f)
                        lineTo(7.0f, 9.27f)
                        lineTo(7.0f, 12.0f)
                        curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                        horizontalLineToRelative(2f)
                        verticalLineToRelative(7.15f)
                        curveToRelative(0f, 0.51f, 0.67f, 0.69f, 0.93f, 0.25f)
                        lineToRelative(2.65f, -4.55f)
                        lineToRelative(3.44f, 3.44f)
                        curveToRelative(0.39f, 0.39f, 1.02f, 0.39f, 1.41f, 0f)
                        curveToRelative(0.4f, -0.39f, 0.4f, -1.02f, 0.01f, -1.41f)
                        close()
                    }
                }.build().also { _flashOff = it }
            }

        private var _flashOn: ImageVector? = null
        val FlashOn: ImageVector
            get() {
                _flashOn?.let { return it }
                return ImageVector.Builder(
                    name = "FlashOn",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(7.0f, 3.0f)
                        verticalLineToRelative(9.0f)
                        curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                        horizontalLineToRelative(2f)
                        verticalLineToRelative(7.15f)
                        curveToRelative(0f, 0.51f, 0.67f, 0.69f, 0.93f, 0.25f)
                        lineToRelative(5.19f, -8.9f)
                        curveToRelative(0.39f, -0.67f, -0.09f, -1.5f, -0.86f, -1.5f)
                        horizontalLineTo(13.0f)
                        lineToRelative(2.49f, -6.65f)
                        curveToRelative(0.25f, -0.65f, -0.23f, -1.35f, -0.93f, -1.35f)
                        horizontalLineTo(8.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                        close()
                    }
                }.build().also { _flashOn = it }
            }

        private var _folderCopy: ImageVector? = null
        val FolderCopy: ImageVector
            get() {
                _folderCopy?.let { return it }
                return ImageVector.Builder(
                    name = "FolderCopy",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(2f, 6.0f)
                        lineTo(2f, 6.0f)
                        curveTo(1.45f, 6.0f, 1f, 6.45f, 1f, 7.0f)
                        verticalLineToRelative(12.0f)
                        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                        horizontalLineToRelative(16.0f)
                        curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                        verticalLineToRelative(0f)
                        curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                        horizontalLineTo(3.0f)
                        verticalLineTo(7.0f)
                        curveTo(3.0f, 6.45f, 2.55f, 6.0f, 2f, 6.0f)
                        close()
                    }
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(21.0f, 4.0f)
                        horizontalLineToRelative(-7.0f)
                        lineToRelative(-1.41f, -1.41f)
                        curveTo(12.21f, 2.21f, 11.7f, 2f, 11.17f, 2f)
                        horizontalLineTo(7.0f)
                        curveTo(5.9f, 2f, 5.01f, 2.9f, 5.01f, 4.0f)
                        lineTo(5.0f, 15.0f)
                        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                        horizontalLineToRelative(14.0f)
                        curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
                        verticalLineTo(6.0f)
                        curveTo(23.0f, 4.9f, 22.1f, 4.0f, 21.0f, 4.0f)
                        close()
                    }
                }.build().also { _folderCopy = it }
            }

        private var _folderZip: ImageVector? = null
        val FolderZip: ImageVector
            get() {
                _folderZip?.let { return it }
                return ImageVector.Builder(
                    name = "FolderZip",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(20.0f, 6.0f)
                        horizontalLineToRelative(-8.0f)
                        lineToRelative(-1.41f, -1.41f)
                        curveTo(10.21f, 4.21f, 9.7f, 4.0f, 9.17f, 4.0f)
                        horizontalLineTo(4.0f)
                        curveTo(2.9f, 4.0f, 2.01f, 4.9f, 2.01f, 6.0f)
                        lineTo(2f, 18.0f)
                        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                        horizontalLineToRelative(16.0f)
                        curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
                        verticalLineTo(8.0f)
                        curveTo(22.0f, 6.9f, 21.1f, 6.0f, 20.0f, 6.0f)
                        close()
                        moveTo(18.0f, 12.0f)
                        horizontalLineToRelative(-2.0f)
                        verticalLineToRelative(2f)
                        horizontalLineToRelative(2f)
                        verticalLineToRelative(2f)
                        horizontalLineToRelative(-2.0f)
                        verticalLineToRelative(2f)
                        horizontalLineToRelative(-2.0f)
                        verticalLineToRelative(-2.0f)
                        horizontalLineToRelative(2f)
                        verticalLineToRelative(-2.0f)
                        horizontalLineToRelative(-2.0f)
                        verticalLineToRelative(-2.0f)
                        horizontalLineToRelative(2f)
                        verticalLineToRelative(-2.0f)
                        horizontalLineToRelative(-2.0f)
                        verticalLineTo(8.0f)
                        horizontalLineToRelative(2f)
                        verticalLineToRelative(2f)
                        horizontalLineToRelative(2f)
                        verticalLineTo(12.0f)
                        close()
                    }
                }.build().also { _folderZip = it }
            }

        private var _gridOff: ImageVector? = null
        val GridOff: ImageVector
            get() {
                _gridOff?.let { return it }
                return ImageVector.Builder(
                    name = "GridOff",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(8.0f, 4.0f)
                        verticalLineToRelative(0.89f)
                        lineToRelative(2f, 2f)
                        lineTo(10.0f, 4.0f)
                        horizontalLineToRelative(4.0f)
                        verticalLineToRelative(4.0f)
                        horizontalLineToRelative(-2.89f)
                        lineToRelative(2f, 2f)
                        lineTo(14.0f, 10.0f)
                        verticalLineToRelative(0.89f)
                        lineToRelative(2f, 2f)
                        lineTo(16.0f, 10.0f)
                        horizontalLineToRelative(4.0f)
                        verticalLineToRelative(4.0f)
                        horizontalLineToRelative(-2.89f)
                        lineToRelative(2f, 2f)
                        lineTo(20.0f, 16.0f)
                        verticalLineToRelative(0.89f)
                        lineToRelative(2f, 2f)
                        lineTo(22.0f, 4.0f)
                        curveToRelative(0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
                        lineTo(5.11f, 2f)
                        lineToRelative(2f, 2f)
                        lineTo(8.0f, 4.0f)
                        close()
                        moveTo(16.0f, 4.0f)
                        horizontalLineToRelative(3.0f)
                        curveToRelative(0.55f, 0f, 1f, 0.45f, 1f, 1f)
                        verticalLineToRelative(3.0f)
                        horizontalLineToRelative(-4.0f)
                        lineTo(16.0f, 4.0f)
                        close()
                        moveTo(22.16f, 21.88f)
                        lineTo(2.12f, 1.84f)
                        curveToRelative(-0.39f, -0.39f, -1.02f, -0.39f, -1.41f, 0f)
                        curveToRelative(-0.39f, 0.39f, -0.39f, 1.02f, 0f, 1.41f)
                        lineTo(2f, 4.55f)
                        lineTo(2f, 20.0f)
                        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                        horizontalLineToRelative(15.45f)
                        lineToRelative(1.3f, 1.3f)
                        curveToRelative(0.39f, 0.39f, 1.02f, 0.39f, 1.41f, 0f)
                        curveToRelative(0.39f, -0.39f, 0.39f, -1.03f, 0f, -1.42f)
                        close()
                        moveTo(10.0f, 12.55f)
                        lineTo(11.45f, 14.0f)
                        lineTo(10.0f, 14.0f)
                        verticalLineToRelative(-1.45f)
                        close()
                        moveTo(4.0f, 6.55f)
                        lineTo(5.45f, 8.0f)
                        lineTo(4.0f, 8.0f)
                        lineTo(4.0f, 6.55f)
                        close()
                        moveTo(8.0f, 20.0f)
                        lineTo(5.0f, 20.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, -0.45f, -1.0f, -1.0f)
                        verticalLineToRelative(-3.0f)
                        horizontalLineToRelative(4.0f)
                        verticalLineToRelative(4.0f)
                        close()
                        moveTo(8.0f, 14.0f)
                        lineTo(4.0f, 14.0f)
                        verticalLineToRelative(-4.0f)
                        horizontalLineToRelative(3.45f)
                        lineToRelative(0.55f, 0.55f)
                        lineTo(8.0f, 14.0f)
                        close()
                        moveTo(14.0f, 20.0f)
                        horizontalLineToRelative(-4.0f)
                        verticalLineToRelative(-4.0f)
                        horizontalLineToRelative(3.45f)
                        lineToRelative(0.55f, 0.55f)
                        lineTo(14.0f, 20.0f)
                        close()
                        moveTo(16.0f, 20.0f)
                        verticalLineToRelative(-1.45f)
                        lineTo(17.45f, 20.0f)
                        lineTo(16.0f, 20.0f)
                        close()
                    }
                }.build().also { _gridOff = it }
            }

        private var _gridOn: ImageVector? = null
        val GridOn: ImageVector
            get() {
                _gridOn?.let { return it }
                return ImageVector.Builder(
                    name = "GridOn",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(20.0f, 2f)
                        lineTo(4.0f, 2f)
                        curveToRelative(-1.1f, 0f, -2.0f, 0.9f, -2.0f, 2f)
                        verticalLineToRelative(16.0f)
                        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                        horizontalLineToRelative(16.0f)
                        curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
                        lineTo(22.0f, 4.0f)
                        curveToRelative(0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
                        close()
                        moveTo(8.0f, 20.0f)
                        lineTo(5.0f, 20.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, -0.45f, -1.0f, -1.0f)
                        verticalLineToRelative(-3.0f)
                        horizontalLineToRelative(4.0f)
                        verticalLineToRelative(4.0f)
                        close()
                        moveTo(8.0f, 14.0f)
                        lineTo(4.0f, 14.0f)
                        verticalLineToRelative(-4.0f)
                        horizontalLineToRelative(4.0f)
                        verticalLineToRelative(4.0f)
                        close()
                        moveTo(8.0f, 8.0f)
                        lineTo(4.0f, 8.0f)
                        lineTo(4.0f, 5.0f)
                        curveToRelative(0f, -0.55f, 0.45f, -1.0f, 1f, -1.0f)
                        horizontalLineToRelative(3.0f)
                        verticalLineToRelative(4.0f)
                        close()
                        moveTo(14.0f, 20.0f)
                        horizontalLineToRelative(-4.0f)
                        verticalLineToRelative(-4.0f)
                        horizontalLineToRelative(4.0f)
                        verticalLineToRelative(4.0f)
                        close()
                        moveTo(14.0f, 14.0f)
                        horizontalLineToRelative(-4.0f)
                        verticalLineToRelative(-4.0f)
                        horizontalLineToRelative(4.0f)
                        verticalLineToRelative(4.0f)
                        close()
                        moveTo(14.0f, 8.0f)
                        horizontalLineToRelative(-4.0f)
                        lineTo(10.0f, 4.0f)
                        horizontalLineToRelative(4.0f)
                        verticalLineToRelative(4.0f)
                        close()
                        moveTo(19.0f, 20.0f)
                        horizontalLineToRelative(-3.0f)
                        verticalLineToRelative(-4.0f)
                        horizontalLineToRelative(4.0f)
                        verticalLineToRelative(3.0f)
                        curveToRelative(0f, 0.55f, -0.45f, 1f, -1.0f, 1f)
                        close()
                        moveTo(20.0f, 14.0f)
                        horizontalLineToRelative(-4.0f)
                        verticalLineToRelative(-4.0f)
                        horizontalLineToRelative(4.0f)
                        verticalLineToRelative(4.0f)
                        close()
                        moveTo(20.0f, 8.0f)
                        horizontalLineToRelative(-4.0f)
                        lineTo(16.0f, 4.0f)
                        horizontalLineToRelative(3.0f)
                        curveToRelative(0.55f, 0f, 1f, 0.45f, 1f, 1f)
                        verticalLineToRelative(3.0f)
                        close()
                    }
                }.build().also { _gridOn = it }
            }

        private var _image: ImageVector? = null
        val Image: ImageVector
            get() {
                _image?.let { return it }
                return ImageVector.Builder(
                    name = "Image",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(21.0f, 19.0f)
                        verticalLineTo(5.0f)
                        curveToRelative(0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
                        horizontalLineTo(5.0f)
                        curveToRelative(-1.1f, 0f, -2.0f, 0.9f, -2.0f, 2f)
                        verticalLineToRelative(14.0f)
                        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                        horizontalLineToRelative(14.0f)
                        curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
                        close()
                        moveTo(8.9f, 13.98f)
                        lineToRelative(2.1f, 2.53f)
                        lineToRelative(3.1f, -3.99f)
                        curveToRelative(0.2f, -0.26f, 0.6f, -0.26f, 0.8f, 0.01f)
                        lineToRelative(3.51f, 4.68f)
                        curveToRelative(0.25f, 0.33f, 0.01f, 0.8f, -0.4f, 0.8f)
                        horizontalLineTo(6.02f)
                        curveToRelative(-0.42f, 0f, -0.65f, -0.48f, -0.39f, -0.81f)
                        lineTo(8.12f, 14.0f)
                        curveToRelative(0.19f, -0.26f, 0.57f, -0.27f, 0.78f, -0.02f)
                        close()
                    }
                }.build().also { _image = it }
            }

        private var _layers: ImageVector? = null
        val Layers: ImageVector
            get() {
                _layers?.let { return it }
                return ImageVector.Builder(
                    name = "Layers",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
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
                }.build().also { _layers = it }
            }

        private var _pages: ImageVector? = null
        val Pages: ImageVector
            get() {
                _pages?.let { return it }
                return ImageVector.Builder(
                    name = "Pages",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(3.0f, 5.0f)
                        verticalLineToRelative(6.0f)
                        horizontalLineToRelative(5.0f)
                        lineToRelative(-0.6f, -2.38f)
                        curveToRelative(-0.18f, -0.74f, 0.48f, -1.4f, 1.22f, -1.22f)
                        lineTo(11.0f, 8.0f)
                        lineTo(11.0f, 3.0f)
                        lineTo(5.0f, 3.0f)
                        curveToRelative(-1.1f, 0f, -2.0f, 0.9f, -2.0f, 2f)
                        close()
                        moveTo(8.0f, 13.0f)
                        lineTo(3.0f, 13.0f)
                        verticalLineToRelative(6.0f)
                        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                        horizontalLineToRelative(6.0f)
                        verticalLineToRelative(-5.0f)
                        lineToRelative(-2.38f, 0.6f)
                        curveToRelative(-0.73f, 0.18f, -1.4f, -0.48f, -1.21f, -1.21f)
                        lineTo(8.0f, 13.0f)
                        close()
                        moveTo(15.38f, 16.6f)
                        lineTo(13.0f, 16.0f)
                        verticalLineToRelative(5.0f)
                        horizontalLineToRelative(6.0f)
                        curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
                        verticalLineToRelative(-6.0f)
                        horizontalLineToRelative(-5.0f)
                        lineToRelative(0.6f, 2.38f)
                        curveToRelative(0.18f, 0.74f, -0.48f, 1.4f, -1.22f, 1.22f)
                        close()
                        moveTo(19.0f, 3.0f)
                        horizontalLineToRelative(-6.0f)
                        verticalLineToRelative(5.0f)
                        lineToRelative(2.38f, -0.6f)
                        curveToRelative(0.73f, -0.18f, 1.4f, 0.48f, 1.21f, 1.21f)
                        lineTo(16.0f, 11.0f)
                        horizontalLineToRelative(5.0f)
                        lineTo(21.0f, 5.0f)
                        curveToRelative(0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
                        close()
                    }
                }.build().also { _pages = it }
            }

        private var _photoCamera: ImageVector? = null
        val PhotoCamera: ImageVector
            get() {
                _photoCamera?.let { return it }
                return ImageVector.Builder(
                    name = "PhotoCamera",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(12.0f, 12.0f)
                        moveToRelative(-3.0f, 0f)
                        arcToRelative(3.0f, 3.0f, 0f, true, true, 6.0f, 0f)
                        arcToRelative(3.0f, 3.0f, 0f, true, true, -6.0f, 0f)
                    }
                    path(fill = SolidColor(Color.Black)) {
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
                }.build().also { _photoCamera = it }
            }

        private var _photoLibrary: ImageVector? = null
        val PhotoLibrary: ImageVector
            get() {
                _photoLibrary?.let { return it }
                return ImageVector.Builder(
                    name = "PhotoLibrary",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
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
                }.build().also { _photoLibrary = it }
            }

        private var _pictureAsPdf: ImageVector? = null
        val PictureAsPdf: ImageVector
            get() {
                _pictureAsPdf?.let { return it }
                return ImageVector.Builder(
                    name = "PictureAsPdf",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(20.0f, 2f)
                        lineTo(8.0f, 2f)
                        curveToRelative(-1.1f, 0f, -2.0f, 0.9f, -2.0f, 2f)
                        verticalLineToRelative(12.0f)
                        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                        horizontalLineToRelative(12.0f)
                        curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
                        lineTo(22.0f, 4.0f)
                        curveToRelative(0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
                        close()
                        moveTo(11.5f, 9.5f)
                        curveToRelative(0f, 0.83f, -0.67f, 1.5f, -1.5f, 1.5f)
                        lineTo(9.0f, 11.0f)
                        verticalLineToRelative(1.25f)
                        curveToRelative(0f, 0.41f, -0.34f, 0.75f, -0.75f, 0.75f)
                        reflectiveCurveToRelative(-0.75f, -0.34f, -0.75f, -0.75f)
                        lineTo(7.5f, 8.0f)
                        curveToRelative(0f, -0.55f, 0.45f, -1.0f, 1f, -1.0f)
                        lineTo(10.0f, 7.0f)
                        curveToRelative(0.83f, 0f, 1.5f, 0.67f, 1.5f, 1.5f)
                        verticalLineToRelative(1f)
                        close()
                        moveTo(16.5f, 11.5f)
                        curveToRelative(0f, 0.83f, -0.67f, 1.5f, -1.5f, 1.5f)
                        horizontalLineToRelative(-2.0f)
                        curveToRelative(-0.28f, 0f, -0.5f, -0.22f, -0.5f, -0.5f)
                        verticalLineToRelative(-5.0f)
                        curveToRelative(0f, -0.28f, 0.22f, -0.5f, 0.5f, -0.5f)
                        horizontalLineToRelative(2f)
                        curveToRelative(0.83f, 0f, 1.5f, 0.67f, 1.5f, 1.5f)
                        verticalLineToRelative(3.0f)
                        close()
                        moveTo(20.5f, 7.75f)
                        curveToRelative(0f, 0.41f, -0.34f, 0.75f, -0.75f, 0.75f)
                        lineTo(19.0f, 8.5f)
                        verticalLineToRelative(1f)
                        horizontalLineToRelative(0.75f)
                        curveToRelative(0.41f, 0f, 0.75f, 0.34f, 0.75f, 0.75f)
                        reflectiveCurveToRelative(-0.34f, 0.75f, -0.75f, 0.75f)
                        lineTo(19.0f, 11.0f)
                        verticalLineToRelative(1.25f)
                        curveToRelative(0f, 0.41f, -0.34f, 0.75f, -0.75f, 0.75f)
                        reflectiveCurveToRelative(-0.75f, -0.34f, -0.75f, -0.75f)
                        lineTo(17.5f, 8.0f)
                        curveToRelative(0f, -0.55f, 0.45f, -1.0f, 1f, -1.0f)
                        horizontalLineToRelative(1.25f)
                        curveToRelative(0.41f, 0f, 0.75f, 0.34f, 0.75f, 0.75f)
                        close()
                        moveTo(9.0f, 9.5f)
                        horizontalLineToRelative(1f)
                        verticalLineToRelative(-1.0f)
                        lineTo(9.0f, 8.5f)
                        verticalLineToRelative(1f)
                        close()
                        moveTo(3.0f, 6.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                        verticalLineToRelative(13.0f)
                        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                        horizontalLineToRelative(13.0f)
                        curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                        reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
                        lineTo(5.0f, 20.0f)
                        curveToRelative(-0.55f, 0f, -1.0f, -0.45f, -1.0f, -1.0f)
                        lineTo(4.0f, 7.0f)
                        curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                        close()
                        moveTo(14.0f, 11.5f)
                        horizontalLineToRelative(1f)
                        verticalLineToRelative(-3.0f)
                        horizontalLineToRelative(-1.0f)
                        verticalLineToRelative(3.0f)
                        close()
                    }
                }.build().also { _pictureAsPdf = it }
            }

        private var _restartAlt: ImageVector? = null
        val RestartAlt: ImageVector
            get() {
                _restartAlt?.let { return it }
                return ImageVector.Builder(
                    name = "RestartAlt",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(12.0f, 5.0f)
                        verticalLineTo(3.21f)
                        curveToRelative(0f, -0.45f, -0.54f, -0.67f, -0.85f, -0.35f)
                        lineTo(8.35f, 5.65f)
                        curveToRelative(-0.2f, 0.2f, -0.2f, 0.51f, 0f, 0.71f)
                        lineToRelative(2.79f, 2.79f)
                        curveTo(11.46f, 9.46f, 12.0f, 9.24f, 12.0f, 8.79f)
                        verticalLineTo(7.0f)
                        curveToRelative(3.31f, 0f, 6.0f, 2.69f, 6.0f, 6.0f)
                        curveToRelative(0f, 2.72f, -1.83f, 5.02f, -4.31f, 5.75f)
                        curveTo(13.27f, 18.87f, 13.0f, 19.27f, 13.0f, 19.7f)
                        verticalLineToRelative(0f)
                        curveToRelative(0f, 0.65f, 0.62f, 1.16f, 1.25f, 0.97f)
                        curveTo(17.57f, 19.7f, 20.0f, 16.64f, 20.0f, 13.0f)
                        curveTo(20.0f, 8.58f, 16.42f, 5.0f, 12.0f, 5.0f)
                        close()
                    }
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(6.0f, 13.0f)
                        curveToRelative(0f, -1.34f, 0.44f, -2.58f, 1.19f, -3.59f)
                        curveToRelative(0.3f, -0.4f, 0.26f, -0.95f, -0.09f, -1.31f)
                        lineToRelative(0f, 0f)
                        curveTo(6.68f, 7.68f, 5.96f, 7.72f, 5.6f, 8.2f)
                        curveTo(4.6f, 9.54f, 4.0f, 11.2f, 4.0f, 13.0f)
                        curveToRelative(0f, 3.64f, 2.43f, 6.7f, 5.75f, 7.67f)
                        curveTo(10.38f, 20.86f, 11.0f, 20.35f, 11.0f, 19.7f)
                        verticalLineToRelative(0f)
                        curveToRelative(0f, -0.43f, -0.27f, -0.83f, -0.69f, -0.95f)
                        curveTo(7.83f, 18.02f, 6.0f, 15.72f, 6.0f, 13.0f)
                        close()
                    }
                }.build().also { _restartAlt = it }
            }

        private var _tune: ImageVector? = null
        val Tune: ImageVector
            get() {
                _tune?.let { return it }
                return ImageVector.Builder(
                    name = "Tune",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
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
                }.build().also { _tune = it }
            }

        private var _viewAgenda: ImageVector? = null
        val ViewAgenda: ImageVector
            get() {
                _viewAgenda?.let { return it }
                return ImageVector.Builder(
                    name = "ViewAgenda",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(19.0f, 13.0f)
                        horizontalLineTo(5.0f)
                        curveToRelative(-1.1f, 0f, -2.0f, 0.9f, -2.0f, 2f)
                        verticalLineToRelative(4.0f)
                        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                        horizontalLineToRelative(14.0f)
                        curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
                        verticalLineToRelative(-4.0f)
                        curveTo(21.0f, 13.9f, 20.1f, 13.0f, 19.0f, 13.0f)
                        close()
                    }
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(19.0f, 3.0f)
                        horizontalLineTo(5.0f)
                        curveTo(3.9f, 3.0f, 3.0f, 3.9f, 3.0f, 5.0f)
                        verticalLineToRelative(4.0f)
                        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                        horizontalLineToRelative(14.0f)
                        curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
                        verticalLineTo(5.0f)
                        curveTo(21.0f, 3.9f, 20.1f, 3.0f, 19.0f, 3.0f)
                        close()
                    }
                }.build().also { _viewAgenda = it }
            }

        private var _visibility: ImageVector? = null
        val Visibility: ImageVector
            get() {
                _visibility?.let { return it }
                return ImageVector.Builder(
                    name = "Visibility",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(12.0f, 4.0f)
                        curveTo(7.0f, 4.0f, 2.73f, 7.11f, 1f, 11.5f)
                        curveTo(2.73f, 15.89f, 7.0f, 19.0f, 12.0f, 19.0f)
                        reflectiveCurveToRelative(9.27f, -3.11f, 11.0f, -7.5f)
                        curveTo(21.27f, 7.11f, 17.0f, 4.0f, 12.0f, 4.0f)
                        close()
                        moveTo(12.0f, 16.5f)
                        curveToRelative(-2.76f, 0f, -5.0f, -2.24f, -5.0f, -5.0f)
                        reflectiveCurveToRelative(2.24f, -5.0f, 5.0f, -5.0f)
                        reflectiveCurveToRelative(5.0f, 2.24f, 5.0f, 5.0f)
                        reflectiveCurveToRelative(-2.24f, 5.0f, -5.0f, 5.0f)
                        close()
                        moveTo(12.0f, 8.5f)
                        curveToRelative(-1.66f, 0f, -3.0f, 1.34f, -3.0f, 3.0f)
                        reflectiveCurveToRelative(1.34f, 3.0f, 3.0f, 3.0f)
                        reflectiveCurveToRelative(3.0f, -1.34f, 3.0f, -3.0f)
                        reflectiveCurveToRelative(-1.34f, -3.0f, -3.0f, -3.0f)
                        close()
                    }
                }.build().also { _visibility = it }
            }

        private var _visibilityOff: ImageVector? = null
        val VisibilityOff: ImageVector
            get() {
                _visibilityOff?.let { return it }
                return ImageVector.Builder(
                    name = "VisibilityOff",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(12.0f, 6.5f)
                        curveToRelative(2.76f, 0f, 5.0f, 2.24f, 5.0f, 5.0f)
                        curveToRelative(0f, 0.51f, -0.1f, 1f, -0.24f, 1.46f)
                        lineToRelative(3.06f, 3.06f)
                        curveToRelative(1.39f, -1.23f, 2.49f, -2.77f, 3.18f, -4.53f)
                        curveTo(21.27f, 7.11f, 17.0f, 4.0f, 12.0f, 4.0f)
                        curveToRelative(-1.27f, 0f, -2.49f, 0.2f, -3.64f, 0.57f)
                        lineToRelative(2.17f, 2.17f)
                        curveToRelative(0.47f, -0.14f, 0.96f, -0.24f, 1.47f, -0.24f)
                        close()
                        moveTo(2.71f, 3.16f)
                        curveToRelative(-0.39f, 0.39f, -0.39f, 1.02f, 0f, 1.41f)
                        lineToRelative(1.97f, 1.97f)
                        curveTo(3.06f, 7.83f, 1.77f, 9.53f, 1f, 11.5f)
                        curveTo(2.73f, 15.89f, 7.0f, 19.0f, 12.0f, 19.0f)
                        curveToRelative(1.52f, 0f, 2.97f, -0.3f, 4.31f, -0.82f)
                        lineToRelative(2.72f, 2.72f)
                        curveToRelative(0.39f, 0.39f, 1.02f, 0.39f, 1.41f, 0f)
                        curveToRelative(0.39f, -0.39f, 0.39f, -1.02f, 0f, -1.41f)
                        lineTo(4.13f, 3.16f)
                        curveToRelative(-0.39f, -0.39f, -1.03f, -0.39f, -1.42f, 0f)
                        close()
                        moveTo(12.0f, 16.5f)
                        curveToRelative(-2.76f, 0f, -5.0f, -2.24f, -5.0f, -5.0f)
                        curveToRelative(0f, -0.77f, 0.18f, -1.5f, 0.49f, -2.14f)
                        lineToRelative(1.57f, 1.57f)
                        curveToRelative(-0.03f, 0.18f, -0.06f, 0.37f, -0.06f, 0.57f)
                        curveToRelative(0f, 1.66f, 1.34f, 3.0f, 3.0f, 3.0f)
                        curveToRelative(0.2f, 0f, 0.38f, -0.03f, 0.57f, -0.07f)
                        lineTo(14.14f, 16.0f)
                        curveToRelative(-0.65f, 0.32f, -1.37f, 0.5f, -2.14f, 0.5f)
                        close()
                        moveTo(14.97f, 11.17f)
                        curveToRelative(-0.15f, -1.4f, -1.25f, -2.49f, -2.64f, -2.64f)
                        lineToRelative(2.64f, 2.64f)
                        close()
                    }
                }.build().also { _visibilityOff = it }
            }

        private var _wifi: ImageVector? = null
        val Wifi: ImageVector
            get() {
                _wifi?.let { return it }
                return ImageVector.Builder(
                    name = "Wifi",
                    defaultWidth = 24.dp,
                    defaultHeight = 24.dp,
                    viewportWidth = 24f,
                    viewportHeight = 24f,
                ).apply {
                    path(fill = SolidColor(Color.Black)) {
                        moveTo(2.06f, 10.06f)
                        curveToRelative(0.51f, 0.51f, 1.32f, 0.56f, 1.87f, 0.1f)
                        curveToRelative(4.67f, -3.84f, 11.45f, -3.84f, 16.13f, -0.01f)
                        curveToRelative(0.56f, 0.46f, 1.38f, 0.42f, 1.89f, -0.09f)
                        curveToRelative(0.59f, -0.59f, 0.55f, -1.57f, -0.1f, -2.1f)
                        curveToRelative(-5.71f, -4.67f, -13.97f, -4.67f, -19.69f, 0f)
                        curveToRelative(-0.65f, 0.52f, -0.7f, 1.5f, -0.1f, 2.1f)
                        close()
                        moveTo(9.82f, 17.82f)
                        lineToRelative(1.47f, 1.47f)
                        curveToRelative(0.39f, 0.39f, 1.02f, 0.39f, 1.41f, 0f)
                        lineToRelative(1.47f, -1.47f)
                        curveToRelative(0.47f, -0.47f, 0.37f, -1.28f, -0.23f, -1.59f)
                        curveToRelative(-1.22f, -0.63f, -2.68f, -0.63f, -3.91f, 0f)
                        curveToRelative(-0.57f, 0.31f, -0.68f, 1.12f, -0.21f, 1.59f)
                        close()
                        moveTo(6.09f, 14.09f)
                        curveToRelative(0.49f, 0.49f, 1.26f, 0.54f, 1.83f, 0.13f)
                        curveToRelative(2.44f, -1.73f, 5.72f, -1.73f, 8.16f, 0f)
                        curveToRelative(0.57f, 0.4f, 1.34f, 0.36f, 1.83f, -0.13f)
                        lineToRelative(0.01f, -0.01f)
                        curveToRelative(0.6f, -0.6f, 0.56f, -1.62f, -0.13f, -2.11f)
                        curveToRelative(-3.44f, -2.49f, -8.13f, -2.49f, -11.58f, 0f)
                        curveToRelative(-0.69f, 0.5f, -0.73f, 1.51f, -0.12f, 2.12f)
                        close()
                    }
                }.build().also { _wifi = it }
            }

    }

    object AutoMirrored {
        object Rounded {
            private var _compareArrows: ImageVector? = null
            val CompareArrows: ImageVector
                get() {
                    _compareArrows?.let { return it }
                    return ImageVector.Builder(
                        name = "CompareArrows",
                        defaultWidth = 24.dp,
                        defaultHeight = 24.dp,
                        viewportWidth = 24f,
                        viewportHeight = 24f, autoMirror = true,
                    ).apply {
                        path(fill = SolidColor(Color.Black)) {
                            moveTo(9.01f, 14.0f)
                            lineTo(3.0f, 14.0f)
                            curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                            reflectiveCurveToRelative(0.45f, 1f, 1f, 1f)
                            horizontalLineToRelative(6.01f)
                            verticalLineToRelative(1.79f)
                            curveToRelative(0f, 0.45f, 0.54f, 0.67f, 0.85f, 0.35f)
                            lineToRelative(2.78f, -2.79f)
                            curveToRelative(0.19f, -0.2f, 0.19f, -0.51f, 0f, -0.71f)
                            lineToRelative(-2.78f, -2.79f)
                            curveToRelative(-0.31f, -0.32f, -0.85f, -0.09f, -0.85f, 0.35f)
                            lineTo(9.01f, 14.0f)
                            close()
                            moveTo(14.99f, 11.79f)
                            lineTo(14.99f, 10.0f)
                            lineTo(21.0f, 10.0f)
                            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
                            horizontalLineToRelative(-6.01f)
                            lineTo(14.99f, 6.21f)
                            curveToRelative(0f, -0.45f, -0.54f, -0.67f, -0.85f, -0.35f)
                            lineToRelative(-2.78f, 2.79f)
                            curveToRelative(-0.19f, 0.2f, -0.19f, 0.51f, 0f, 0.71f)
                            lineToRelative(2.78f, 2.79f)
                            curveToRelative(0.31f, 0.31f, 0.85f, 0.09f, 0.85f, -0.36f)
                            close()
                        }
                    }.build().also { _compareArrows = it }
                }

            private var _openInNew: ImageVector? = null
            val OpenInNew: ImageVector
                get() {
                    _openInNew?.let { return it }
                    return ImageVector.Builder(
                        name = "OpenInNew",
                        defaultWidth = 24.dp,
                        defaultHeight = 24.dp,
                        viewportWidth = 24f,
                        viewportHeight = 24f, autoMirror = true,
                    ).apply {
                        path(fill = SolidColor(Color.Black)) {
                            moveTo(18.0f, 19.0f)
                            horizontalLineTo(6.0f)
                            curveToRelative(-0.55f, 0f, -1.0f, -0.45f, -1.0f, -1.0f)
                            verticalLineTo(6.0f)
                            curveToRelative(0f, -0.55f, 0.45f, -1.0f, 1f, -1.0f)
                            horizontalLineToRelative(5.0f)
                            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
                            horizontalLineTo(5.0f)
                            curveToRelative(-1.11f, 0f, -2.0f, 0.9f, -2.0f, 2f)
                            verticalLineToRelative(14.0f)
                            curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
                            horizontalLineToRelative(14.0f)
                            curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2.0f)
                            verticalLineToRelative(-6.0f)
                            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                            reflectiveCurveToRelative(-1.0f, 0.45f, -1.0f, 1f)
                            verticalLineToRelative(5.0f)
                            curveToRelative(0f, 0.55f, -0.45f, 1f, -1.0f, 1f)
                            close()
                            moveTo(14.0f, 4.0f)
                            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                            horizontalLineToRelative(2.59f)
                            lineToRelative(-9.13f, 9.13f)
                            curveToRelative(-0.39f, 0.39f, -0.39f, 1.02f, 0f, 1.41f)
                            curveToRelative(0.39f, 0.39f, 1.02f, 0.39f, 1.41f, 0f)
                            lineTo(19.0f, 6.41f)
                            verticalLineTo(9.0f)
                            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                            reflectiveCurveToRelative(1f, -0.45f, 1f, -1.0f)
                            verticalLineTo(4.0f)
                            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                            horizontalLineToRelative(-5.0f)
                            curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                            close()
                        }
                    }.build().also { _openInNew = it }
                }

            private var _rotateRight: ImageVector? = null
            val RotateRight: ImageVector
                get() {
                    _rotateRight?.let { return it }
                    return ImageVector.Builder(
                        name = "RotateRight",
                        defaultWidth = 24.dp,
                        defaultHeight = 24.dp,
                        viewportWidth = 24f,
                        viewportHeight = 24f, autoMirror = true,
                    ).apply {
                        path(fill = SolidColor(Color.Black)) {
                            moveTo(14.83f, 4.83f)
                            lineTo(12.7f, 2.7f)
                            curveToRelative(-0.62f, -0.62f, -1.7f, -0.18f, -1.7f, 0.71f)
                            verticalLineToRelative(0.66f)
                            curveTo(7.06f, 4.56f, 4.0f, 7.92f, 4.0f, 12.0f)
                            curveToRelative(0f, 3.64f, 2.43f, 6.71f, 5.77f, 7.68f)
                            curveToRelative(0.62f, 0.18f, 1.23f, -0.32f, 1.23f, -0.96f)
                            verticalLineToRelative(-0.03f)
                            curveToRelative(0f, -0.43f, -0.27f, -0.82f, -0.68f, -0.94f)
                            curveTo(7.82f, 17.03f, 6.0f, 14.73f, 6.0f, 12.0f)
                            curveToRelative(0f, -2.97f, 2.16f, -5.43f, 5.0f, -5.91f)
                            verticalLineToRelative(1.53f)
                            curveToRelative(0f, 0.89f, 1.07f, 1.33f, 1.7f, 0.71f)
                            lineToRelative(2.13f, -2.08f)
                            curveToRelative(0.4f, -0.38f, 0.4f, -1.02f, 0f, -1.42f)
                            close()
                            moveTo(19.67f, 9.76f)
                            curveToRelative(-0.16f, -0.55f, -0.38f, -1.08f, -0.66f, -1.59f)
                            curveToRelative(-0.31f, -0.57f, -1.1f, -0.66f, -1.56f, -0.2f)
                            lineToRelative(-0.01f, 0.01f)
                            curveToRelative(-0.31f, 0.31f, -0.38f, 0.78f, -0.17f, 1.16f)
                            curveToRelative(0.2f, 0.37f, 0.36f, 0.76f, 0.48f, 1.16f)
                            curveToRelative(0.12f, 0.42f, 0.51f, 0.7f, 0.94f, 0.7f)
                            horizontalLineToRelative(0.02f)
                            curveToRelative(0.65f, 0f, 1.15f, -0.62f, 0.96f, -1.24f)
                            close()
                            moveTo(13.0f, 18.68f)
                            verticalLineToRelative(0.02f)
                            curveToRelative(0f, 0.65f, 0.62f, 1.14f, 1.24f, 0.96f)
                            curveToRelative(0.55f, -0.16f, 1.08f, -0.38f, 1.59f, -0.66f)
                            curveToRelative(0.57f, -0.31f, 0.66f, -1.1f, 0.2f, -1.56f)
                            lineToRelative(-0.02f, -0.02f)
                            curveToRelative(-0.31f, -0.31f, -0.78f, -0.38f, -1.16f, -0.17f)
                            curveToRelative(-0.37f, 0.21f, -0.76f, 0.37f, -1.16f, 0.49f)
                            curveToRelative(-0.41f, 0.12f, -0.69f, 0.51f, -0.69f, 0.94f)
                            close()
                            moveTo(17.44f, 16.03f)
                            curveToRelative(0.46f, 0.46f, 1.25f, 0.37f, 1.56f, -0.2f)
                            curveToRelative(0.28f, -0.51f, 0.5f, -1.04f, 0.67f, -1.59f)
                            curveToRelative(0.18f, -0.62f, -0.31f, -1.24f, -0.96f, -1.24f)
                            horizontalLineToRelative(-0.02f)
                            curveToRelative(-0.44f, 0f, -0.82f, 0.28f, -0.94f, 0.7f)
                            curveToRelative(-0.12f, 0.4f, -0.28f, 0.79f, -0.48f, 1.17f)
                            curveToRelative(-0.21f, 0.38f, -0.13f, 0.86f, 0.17f, 1.16f)
                            close()
                        }
                    }.build().also { _rotateRight = it }
                }

            private var _undo: ImageVector? = null
            val Undo: ImageVector
                get() {
                    _undo?.let { return it }
                    return ImageVector.Builder(
                        name = "Undo",
                        defaultWidth = 24.dp,
                        defaultHeight = 24.dp,
                        viewportWidth = 24f,
                        viewportHeight = 24f, autoMirror = true,
                    ).apply {
                        path(fill = SolidColor(Color.Black)) {
                            moveTo(12.5f, 8.0f)
                            curveToRelative(-2.65f, 0f, -5.05f, 0.99f, -6.9f, 2.6f)
                            lineTo(3.71f, 8.71f)
                            curveTo(3.08f, 8.08f, 2f, 8.52f, 2f, 9.41f)
                            verticalLineTo(15.0f)
                            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                            horizontalLineToRelative(5.59f)
                            curveToRelative(0.89f, 0f, 1.34f, -1.08f, 0.71f, -1.71f)
                            lineToRelative(-1.91f, -1.91f)
                            curveToRelative(1.39f, -1.16f, 3.16f, -1.88f, 5.12f, -1.88f)
                            curveToRelative(3.16f, 0f, 5.89f, 1.84f, 7.19f, 4.5f)
                            curveToRelative(0.27f, 0.56f, 0.91f, 0.84f, 1.5f, 0.64f)
                            curveToRelative(0.71f, -0.23f, 1.07f, -1.04f, 0.75f, -1.72f)
                            curveTo(20.23f, 10.42f, 16.65f, 8.0f, 12.5f, 8.0f)
                            close()
                        }
                    }.build().also { _undo = it }
                }

            private var _viewList: ImageVector? = null
            val ViewList: ImageVector
                get() {
                    _viewList?.let { return it }
                    return ImageVector.Builder(
                        name = "ViewList",
                        defaultWidth = 24.dp,
                        defaultHeight = 24.dp,
                        viewportWidth = 24f,
                        viewportHeight = 24f, autoMirror = true,
                    ).apply {
                        path(fill = SolidColor(Color.Black)) {
                            moveTo(4.0f, 14.0f)
                            horizontalLineToRelative(2f)
                            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                            verticalLineToRelative(-2.0f)
                            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                            horizontalLineTo(4.0f)
                            curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                            verticalLineToRelative(2f)
                            curveTo(3.0f, 13.55f, 3.45f, 14.0f, 4.0f, 14.0f)
                            close()
                            moveTo(4.0f, 19.0f)
                            horizontalLineToRelative(2f)
                            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                            verticalLineToRelative(-2.0f)
                            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                            horizontalLineTo(4.0f)
                            curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                            verticalLineToRelative(2f)
                            curveTo(3.0f, 18.55f, 3.45f, 19.0f, 4.0f, 19.0f)
                            close()
                            moveTo(4.0f, 9.0f)
                            horizontalLineToRelative(2f)
                            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                            verticalLineTo(6.0f)
                            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                            horizontalLineTo(4.0f)
                            curveTo(3.45f, 5.0f, 3.0f, 5.45f, 3.0f, 6.0f)
                            verticalLineToRelative(2f)
                            curveTo(3.0f, 8.55f, 3.45f, 9.0f, 4.0f, 9.0f)
                            close()
                            moveTo(9.0f, 14.0f)
                            horizontalLineToRelative(11.0f)
                            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                            verticalLineToRelative(-2.0f)
                            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                            horizontalLineTo(9.0f)
                            curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                            verticalLineToRelative(2f)
                            curveTo(8.0f, 13.55f, 8.45f, 14.0f, 9.0f, 14.0f)
                            close()
                            moveTo(9.0f, 19.0f)
                            horizontalLineToRelative(11.0f)
                            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                            verticalLineToRelative(-2.0f)
                            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                            horizontalLineTo(9.0f)
                            curveToRelative(-0.55f, 0f, -1.0f, 0.45f, -1.0f, 1f)
                            verticalLineToRelative(2f)
                            curveTo(8.0f, 18.55f, 8.45f, 19.0f, 9.0f, 19.0f)
                            close()
                            moveTo(8.0f, 6.0f)
                            verticalLineToRelative(2f)
                            curveToRelative(0f, 0.55f, 0.45f, 1f, 1f, 1f)
                            horizontalLineToRelative(11.0f)
                            curveToRelative(0.55f, 0f, 1f, -0.45f, 1f, -1.0f)
                            verticalLineTo(6.0f)
                            curveToRelative(0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                            horizontalLineTo(9.0f)
                            curveTo(8.45f, 5.0f, 8.0f, 5.45f, 8.0f, 6.0f)
                            close()
                        }
                    }.build().also { _viewList = it }
                }

        }
    }
}
