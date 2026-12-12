package com.talkora.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Clean thin-stroke vector icon set crafted to match the visual reference
 * (1.75dp rounded stroke, 24dp viewport) without requiring extra icon packs.
 */
object TalkoraIcons {
    private val ink = SolidColor(Color.Black)

    private fun strokeIcon(
        name: String,
        strokeWidth: Float = 1.8f,
        block: ImageVector.Builder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply(block).build()

    private fun ImageVector.Builder.strokePath(
        width: Float = 1.8f,
        body: PathBuilder.() -> Unit,
    ) = path(
        stroke = ink,
        strokeLineWidth = width,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = body,
    )

    private fun ImageVector.Builder.fillPath(
        body: PathBuilder.() -> Unit,
    ) = path(
        fill = ink,
        pathFillType = PathFillType.NonZero,
        pathBuilder = body,
    )

    private fun lined(name: String, vararg paths: String): ImageVector = ImageVector.Builder(
        name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
    ).apply {
        paths.forEach {
            addPath(
                pathData = addPathNodes(it), stroke = ink, strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()

    val Paperclip: ImageVector by lazy {
        lined("Paperclip", "M21.4 11.1 12.2 20.2a6 6 0 0 1-8.5-8.5l9.2-9.2a4 4 0 0 1 5.7 5.7l-9.2 9.2a2 2 0 0 1-2.8-2.8l8.5-8.5")
    }
    val Sticker: ImageVector by lazy {
        lined("Sticker", "M15.5 3H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2V8.5L15.5 3z", "M14 3v4a2 2 0 0 0 2 2h4", "M8 13h0.01", "M16 13h0.01", "M10 16s0.8 1 2 1 2-1 2-1")
    }
    val Gift: ImageVector by lazy {
        lined("Gift", "M4 11h16v9a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1z", "M3 7h18v4H3z", "M12 7v14", "M12 7S10.5 3 8 3a2 2 0 0 0 0 4", "M12 7s1.5-4 4-4a2 2 0 0 1 0 4")
    }
    val Once: ImageVector by lazy {
        lined("Once", "M12 3a9 9 0 0 1 9 9", "M21 12a9 9 0 0 1-9 9", "M12 21a9 9 0 0 1-9-9", "M3 12a9 9 0 0 1 2.2-5.9", "M7.6 4.2A9 9 0 0 1 9 3.5", "M10.5 9.5 12.5 8v8")
    }
    val FlashOn: ImageVector by lazy { lined("FlashOn", "M13 2 4 14h7l-1 8 9-12h-7z") }
    val FlashOff: ImageVector by lazy { lined("FlashOff", "M10.5 5.3 13 2l-0.8 6", "M15.5 10H19l-2.7 3.6", "M13.6 17.2 10 22l1-8H4l3.6-4.8", "M3 3l18 18") }
    val Document: ImageVector by lazy {
        lined("Document", "M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z", "M14 2v6h6", "M8 13h8", "M8 17h5")
    }

    val Search: ImageVector by lazy {
        strokeIcon("Search") {
            strokePath {
                moveTo(11f, 4f)
                arcTo(7f, 7f, 0f, true, true, 11f, 18f)
                arcTo(7f, 7f, 0f, true, true, 11f, 4f)
            }
            strokePath {
                moveTo(20f, 20f)
                lineTo(16.2f, 16.2f)
            }
        }
    }

    val Camera: ImageVector by lazy {
        strokeIcon("Camera") {
            strokePath {
                moveTo(4f, 8.5f)
                curveTo(4f, 7.4f, 4.9f, 6.5f, 6f, 6.5f)
                lineTo(8.2f, 6.5f)
                lineTo(9.5f, 4.8f)
                curveTo(9.8f, 4.3f, 10.4f, 4f, 11f, 4f)
                lineTo(13f, 4f)
                curveTo(13.6f, 4f, 14.2f, 4.3f, 14.5f, 4.8f)
                lineTo(15.8f, 6.5f)
                lineTo(18f, 6.5f)
                curveTo(19.1f, 6.5f, 20f, 7.4f, 20f, 8.5f)
                lineTo(20f, 17.5f)
                curveTo(20f, 18.6f, 19.1f, 19.5f, 18f, 19.5f)
                lineTo(6f, 19.5f)
                curveTo(4.9f, 19.5f, 4f, 18.6f, 4f, 17.5f)
                close()
            }
            strokePath {
                moveTo(12f, 10f)
                arcTo(3f, 3f, 0f, true, true, 12f, 16f)
                arcTo(3f, 3f, 0f, true, true, 12f, 10f)
            }
        }
    }

    val MoreHorizontal: ImageVector by lazy {
        strokeIcon("MoreHorizontal") {
            fillPath {
                for (x in listOf(3.7f, 10.2f, 16.7f)) {
                    moveTo(x, 12f)
                    arcToRelative(1.8f, 1.8f, 0f, true, true, 3.6f, 0f)
                    arcToRelative(1.8f, 1.8f, 0f, true, true, -3.6f, 0f)
                    close()
                }
            }
        }
    }

    val Back: ImageVector by lazy {
        strokeIcon("Back") {
            strokePath {
                moveTo(14.5f, 6f)
                lineTo(8.5f, 12f)
                lineTo(14.5f, 18f)
            }
        }
    }

    val ChevronRight: ImageVector by lazy {
        strokeIcon("ChevronRight") {
            strokePath {
                moveTo(9.5f, 6f)
                lineTo(15.5f, 12f)
                lineTo(9.5f, 18f)
            }
        }
    }

    val ArrowRight: ImageVector by lazy {
        strokeIcon("ArrowRight") {
            strokePath(2f) {
                moveTo(5f, 12f)
                lineTo(19f, 12f)
                moveTo(13f, 6f)
                lineTo(19f, 12f)
                lineTo(13f, 18f)
            }
        }
    }

    val Bookmark: ImageVector by lazy {
        strokeIcon("Bookmark") {
            strokePath(1.85f) {
                moveTo(6.5f, 4.5f)
                curveTo(6.5f, 3.67f, 7.17f, 3f, 8f, 3f)
                lineTo(16f, 3f)
                curveTo(16.83f, 3f, 17.5f, 3.67f, 17.5f, 4.5f)
                lineTo(17.5f, 20.5f)
                lineTo(12f, 16.5f)
                lineTo(6.5f, 20.5f)
                close()
            }
        }
    }

    val BookmarkFilled: ImageVector by lazy {
        strokeIcon("BookmarkFilled") {
            fillPath {
                moveTo(6.5f, 4.5f)
                curveTo(6.5f, 3.67f, 7.17f, 3f, 8f, 3f)
                lineTo(16f, 3f)
                curveTo(16.83f, 3f, 17.5f, 3.67f, 17.5f, 4.5f)
                lineTo(17.5f, 20.5f)
                lineTo(12f, 16.5f)
                lineTo(6.5f, 20.5f)
                close()
            }
        }
    }

    val Heart: ImageVector by lazy {
        strokeIcon("Heart") {
            strokePath(1.9f) {
                moveTo(12f, 20.5f)
                curveTo(12f, 20.5f, 3.5f, 15.1f, 3.5f, 9.2f)
                curveTo(3.5f, 6.2f, 5.8f, 4f, 8.6f, 4f)
                curveTo(10.3f, 4f, 11.4f, 4.9f, 12f, 6f)
                curveTo(12.6f, 4.9f, 13.7f, 4f, 15.4f, 4f)
                curveTo(18.2f, 4f, 20.5f, 6.2f, 20.5f, 9.2f)
                curveTo(20.5f, 15.1f, 12f, 20.5f, 12f, 20.5f)
                close()
            }
        }
    }

    /** The heart, filled: a like that is on. Tint it (red) where it is used. */
    val HeartFilled: ImageVector by lazy {
        androidx.compose.ui.graphics.vector.ImageVector.Builder(
            name = "HeartFilled", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
        ).apply {
            addPath(
                pathData = androidx.compose.ui.graphics.vector.PathBuilder().apply {
                moveTo(12f, 20.5f)
                curveTo(12f, 20.5f, 3.5f, 15.1f, 3.5f, 9.2f)
                curveTo(3.5f, 6.2f, 5.8f, 4f, 8.6f, 4f)
                curveTo(10.3f, 4f, 11.4f, 4.9f, 12f, 6f)
                curveTo(12.6f, 4.9f, 13.7f, 4f, 15.4f, 4f)
                curveTo(18.2f, 4f, 20.5f, 6.2f, 20.5f, 9.2f)
                curveTo(20.5f, 15.1f, 12f, 20.5f, 12f, 20.5f)
                close()
                }.nodes,
                fill = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black),
            )
        }.build()
    }

    val Plus: ImageVector by lazy {
        strokeIcon("Plus") {
            strokePath {
                moveTo(12f, 5f); lineTo(12f, 19f)
                moveTo(5f, 12f); lineTo(19f, 12f)
            }
        }
    }

    val Close: ImageVector by lazy {
        strokeIcon("Close") {
            strokePath {
                moveTo(6f, 6f); lineTo(18f, 18f)
                moveTo(18f, 6f); lineTo(6f, 18f)
            }
        }
    }

    val Check: ImageVector by lazy {
        strokeIcon("Check") {
            strokePath(2f) {
                moveTo(5f, 12.5f)
                lineTo(9.5f, 17f)
                lineTo(19f, 7.5f)
            }
        }
    }

    val DoubleCheck: ImageVector by lazy {
        strokeIcon("DoubleCheck") {
            strokePath(1.9f) {
                moveTo(2.5f, 12.5f)
                lineTo(6.5f, 16.5f)
                lineTo(14.5f, 8.5f)
            }
            strokePath(1.9f) {
                moveTo(9f, 13.5f)
                lineTo(11.8f, 16.5f)
                lineTo(20.5f, 7.8f)
            }
        }
    }

    /** Three arcs over a dot. */
    val Wifi: ImageVector by lazy {
        strokeIcon("Wifi") {
            strokePath {
                moveTo(3.5f, 9.5f); curveTo(8.2f, 5.2f, 15.8f, 5.2f, 20.5f, 9.5f)
                moveTo(6.4f, 12.6f); curveTo(9.6f, 9.8f, 14.4f, 9.8f, 17.6f, 12.6f)
                moveTo(9.3f, 15.6f); curveTo(10.9f, 14.3f, 13.1f, 14.3f, 14.7f, 15.6f)
            }
            strokePath {
                moveTo(12f, 18.6f); lineTo(12.01f, 18.6f)
            }
        }
    }

    val Clock: ImageVector by lazy {
        strokeIcon("Clock") {
            strokePath {
                moveTo(12f, 4f)
                arcTo(8f, 8f, 0f, true, true, 12f, 20f)
                arcTo(8f, 8f, 0f, true, true, 12f, 4f)
            }
            strokePath {
                moveTo(12f, 8f); lineTo(12f, 12.5f); lineTo(15f, 14f)
            }
        }
    }

    val PinFilled: ImageVector by lazy {
        strokeIcon("PinFilled") {
            fillPath {
                moveTo(14.7f, 3.3f)
                lineTo(20.7f, 9.3f)
                lineTo(19.3f, 10.7f)
                lineTo(18.1f, 9.9f)
                lineTo(14.2f, 13.8f)
                lineTo(15f, 16.4f)
                lineTo(13.6f, 17.8f)
                lineTo(10.1f, 14.3f)
                lineTo(4.7f, 19.7f)
                lineTo(4.3f, 19.3f)
                lineTo(9.7f, 13.9f)
                lineTo(6.2f, 10.4f)
                lineTo(7.6f, 9f)
                lineTo(10.2f, 9.8f)
                lineTo(14.1f, 5.9f)
                lineTo(13.3f, 4.7f)
                close()
            }
        }
    }

    val PinOutline: ImageVector by lazy {
        strokeIcon("PinOutline") {
            strokePath {
                moveTo(15f, 4f)
                lineTo(20f, 9f)
                lineTo(18.5f, 10.5f)
                lineTo(17.5f, 10f)
                lineTo(13.8f, 13.7f)
                lineTo(14.5f, 16.2f)
                lineTo(13.2f, 17.5f)
                lineTo(6.5f, 10.8f)
                lineTo(7.8f, 9.5f)
                lineTo(10.3f, 10.2f)
                lineTo(14f, 6.5f)
                lineTo(13.5f, 5.5f)
                close()
                moveTo(9.8f, 14.2f)
                lineTo(4.5f, 19.5f)
            }
        }
    }

    val ChatBubble: ImageVector by lazy {
        strokeIcon("ChatBubble") {
            strokePath {
                moveTo(12f, 4.5f)
                curveTo(7.6f, 4.5f, 4f, 7.6f, 4f, 11.5f)
                curveTo(4f, 13.2f, 4.7f, 14.8f, 5.8f, 16f)
                lineTo(4.5f, 19.5f)
                lineTo(8.5f, 18.2f)
                curveTo(9.6f, 18.6f, 10.8f, 18.8f, 12f, 18.8f)
                curveTo(16.4f, 18.8f, 20f, 15.6f, 20f, 11.5f)
                curveTo(20f, 7.6f, 16.4f, 4.5f, 12f, 4.5f)
                close()
            }
        }
    }

    val ChatBubbleActive: ImageVector by lazy {
        strokeIcon("ChatBubbleActive") {
            strokePath(2.2f) {
                moveTo(12f, 4.5f)
                curveTo(7.6f, 4.5f, 4f, 7.6f, 4f, 11.5f)
                curveTo(4f, 13.2f, 4.7f, 14.8f, 5.8f, 16f)
                lineTo(4.5f, 19.5f)
                lineTo(8.5f, 18.2f)
                curveTo(9.6f, 18.6f, 10.8f, 18.8f, 12f, 18.8f)
                curveTo(16.4f, 18.8f, 20f, 15.6f, 20f, 11.5f)
                curveTo(20f, 7.6f, 16.4f, 4.5f, 12f, 4.5f)
                close()
            }
        }
    }

    /** A handset: a device, not a call. */
    /** Relay Verified: a scalloped seal with a check in it. */
    val Verified: ImageVector by lazy {
        strokeIcon("Verified") {
            strokePath {
                moveTo(10.53f, 3.79f)
                quadTo(12.00f, 2.70f, 13.47f, 3.79f)
                quadTo(14.95f, 4.89f, 16.76f, 5.16f)
                quadTo(18.58f, 5.42f, 18.84f, 7.24f)
                quadTo(19.11f, 9.05f, 20.21f, 10.53f)
                quadTo(21.30f, 12.00f, 20.21f, 13.47f)
                quadTo(19.11f, 14.95f, 18.84f, 16.76f)
                quadTo(18.58f, 18.58f, 16.76f, 18.84f)
                quadTo(14.95f, 19.11f, 13.47f, 20.21f)
                quadTo(12.00f, 21.30f, 10.53f, 20.21f)
                quadTo(9.05f, 19.11f, 7.24f, 18.84f)
                quadTo(5.42f, 18.58f, 5.16f, 16.76f)
                quadTo(4.89f, 14.95f, 3.79f, 13.47f)
                quadTo(2.70f, 12.00f, 3.79f, 10.53f)
                quadTo(4.89f, 9.05f, 5.16f, 7.24f)
                quadTo(5.42f, 5.42f, 7.24f, 5.16f)
                quadTo(9.05f, 4.89f, 10.53f, 3.79f)
                close()
                moveTo(8.6f, 12.2f); lineTo(11f, 14.6f); lineTo(15.6f, 9.8f)
            }
        }
    }

    /** A wallet: the body, the flap behind it and the clasp on the right. */
    val Wallet: ImageVector by lazy {
        strokeIcon("Wallet") {
            strokePath {
                moveTo(6.5f, 7f); lineTo(16f, 4.3f); curveTo(16.8f, 4.1f, 17.5f, 4.7f, 17.5f, 5.5f); lineTo(17.5f, 7f)
                moveTo(6f, 7f); lineTo(18f, 7f)
                curveTo(19.1f, 7f, 20f, 7.9f, 20f, 9f); lineTo(20f, 17.5f)
                curveTo(20f, 18.6f, 19.1f, 19.5f, 18f, 19.5f); lineTo(6f, 19.5f)
                curveTo(4.9f, 19.5f, 4f, 18.6f, 4f, 17.5f); lineTo(4f, 9f)
                curveTo(4f, 7.9f, 4.9f, 7f, 6f, 7f); close()
                moveTo(20f, 11f); lineTo(16.5f, 11f)
                curveTo(15.4f, 11f, 14.5f, 11.9f, 14.5f, 13f)
                curveTo(14.5f, 14.1f, 15.4f, 15f, 16.5f, 15f); lineTo(20f, 15f)
                moveTo(16.7f, 13f); lineTo(16.8f, 13f)
            }
        }
    }

    /** New message: a rounded square, open at the top right, with a pencil across it. */
    val Compose: ImageVector by lazy {
        strokeIcon("Compose") {
            strokePath {
                moveTo(12f, 4.5f); lineTo(7f, 4.5f)
                curveTo(5.6f, 4.5f, 4.5f, 5.6f, 4.5f, 7f)
                lineTo(4.5f, 17f)
                curveTo(4.5f, 18.4f, 5.6f, 19.5f, 7f, 19.5f)
                lineTo(17f, 19.5f)
                curveTo(18.4f, 19.5f, 19.5f, 18.4f, 19.5f, 17f)
                lineTo(19.5f, 12f)
                moveTo(17.6f, 3.9f); lineTo(20.1f, 6.4f); lineTo(12.2f, 14.3f); lineTo(9.2f, 14.8f); lineTo(9.7f, 11.8f); close()
            }
        }
    }

    val Smartphone: ImageVector by lazy {
        strokeIcon("Smartphone") {
            strokePath {
                moveTo(8.5f, 3.5f)
                lineTo(15.5f, 3.5f)
                curveTo(16.6f, 3.5f, 17.5f, 4.4f, 17.5f, 5.5f)
                lineTo(17.5f, 18.5f)
                curveTo(17.5f, 19.6f, 16.6f, 20.5f, 15.5f, 20.5f)
                lineTo(8.5f, 20.5f)
                curveTo(7.4f, 20.5f, 6.5f, 19.6f, 6.5f, 18.5f)
                lineTo(6.5f, 5.5f)
                curveTo(6.5f, 4.4f, 7.4f, 3.5f, 8.5f, 3.5f)
                close()
            }
            strokePath {
                moveTo(10.5f, 17.5f)
                lineTo(13.5f, 17.5f)
            }
        }
    }

    val Phone: ImageVector by lazy {
        strokeIcon("Phone") {
            strokePath {
                moveTo(6.5f, 4.5f)
                lineTo(9.4f, 4.5f)
                curveTo(9.9f, 4.5f, 10.3f, 4.9f, 10.4f, 5.4f)
                lineTo(11f, 8.2f)
                curveTo(11.1f, 8.7f, 10.9f, 9.2f, 10.5f, 9.5f)
                lineTo(8.9f, 10.6f)
                curveTo(9.9f, 12.6f, 11.4f, 14.1f, 13.4f, 15.1f)
                lineTo(14.5f, 13.5f)
                curveTo(14.8f, 13.1f, 15.3f, 12.9f, 15.8f, 13f)
                lineTo(18.6f, 13.6f)
                curveTo(19.1f, 13.7f, 19.5f, 14.1f, 19.5f, 14.6f)
                lineTo(19.5f, 17.5f)
                curveTo(19.5f, 18.6f, 18.6f, 19.5f, 17.5f, 19.5f)
                curveTo(10.3f, 19.5f, 4.5f, 13.7f, 4.5f, 6.5f)
                curveTo(4.5f, 5.4f, 5.4f, 4.5f, 6.5f, 4.5f)
                close()
            }
        }
    }

    val PhoneHangup: ImageVector by lazy {
        strokeIcon("PhoneHangup") {
            fillPath {
                moveTo(21.2f, 13.2f)
                curveTo(18.7f, 10.8f, 15.5f, 9.5f, 12f, 9.5f)
                curveTo(8.5f, 9.5f, 5.3f, 10.8f, 2.8f, 13.2f)
                curveTo(2.3f, 13.7f, 2.3f, 14.5f, 2.8f, 15f)
                lineTo(4.7f, 16.9f)
                curveTo(5.2f, 17.4f, 6f, 17.4f, 6.5f, 16.9f)
                lineTo(8.2f, 15.4f)
                curveTo(8.5f, 15.1f, 8.7f, 14.7f, 8.7f, 14.3f)
                lineTo(8.7f, 12.7f)
                curveTo(9.7f, 12.3f, 10.8f, 12.1f, 12f, 12.1f)
                curveTo(13.2f, 12.1f, 14.3f, 12.3f, 15.3f, 12.7f)
                lineTo(15.3f, 14.3f)
                curveTo(15.3f, 14.7f, 15.5f, 15.1f, 15.8f, 15.4f)
                lineTo(17.5f, 16.9f)
                curveTo(18f, 17.4f, 18.8f, 17.4f, 19.3f, 16.9f)
                lineTo(21.2f, 15f)
                curveTo(21.7f, 14.5f, 21.7f, 13.7f, 21.2f, 13.2f)
                close()
            }
        }
    }

    val PersonCircle: ImageVector by lazy {
        strokeIcon("PersonCircle") {
            strokePath {
                moveTo(12f, 3.5f)
                arcTo(8.5f, 8.5f, 0f, true, true, 12f, 20.5f)
                arcTo(8.5f, 8.5f, 0f, true, true, 12f, 3.5f)
            }
            strokePath {
                moveTo(12f, 7.5f)
                arcTo(2.7f, 2.7f, 0f, true, true, 12f, 12.9f)
                arcTo(2.7f, 2.7f, 0f, true, true, 12f, 7.5f)
            }
            strokePath {
                moveTo(7.2f, 18.2f)
                curveTo(8.3f, 16.3f, 10f, 15.4f, 12f, 15.4f)
                curveTo(14f, 15.4f, 15.7f, 16.3f, 16.8f, 18.2f)
            }
        }
    }

    /** Two people: the Friends tab. */
    val Friends: ImageVector by lazy {
        strokeIcon("Friends") {
            strokePath {
                moveTo(9f, 5f)
                arcTo(3.2f, 3.2f, 0f, true, true, 9f, 11.4f)
                arcTo(3.2f, 3.2f, 0f, true, true, 9f, 5f)
            }
            strokePath {
                moveTo(3f, 19.5f)
                curveTo(3.6f, 16.2f, 6f, 14.4f, 9f, 14.4f)
                curveTo(12f, 14.4f, 14.4f, 16.2f, 15f, 19.5f)
            }
            strokePath {
                moveTo(15.5f, 5.3f)
                curveTo(17.2f, 5.5f, 18.4f, 6.8f, 18.4f, 8.3f)
                curveTo(18.4f, 9.8f, 17.2f, 11.1f, 15.5f, 11.3f)
            }
            strokePath {
                moveTo(17.6f, 14.8f)
                curveTo(19.4f, 15.5f, 20.6f, 17.2f, 21f, 19.5f)
            }
        }
    }

    /** A person with a plus: add a friend. */
    val PersonAdd: ImageVector by lazy {
        strokeIcon("PersonAdd") {
            strokePath {
                moveTo(10f, 4.8f)
                arcTo(3.3f, 3.3f, 0f, true, true, 10f, 11.4f)
                arcTo(3.3f, 3.3f, 0f, true, true, 10f, 4.8f)
            }
            strokePath {
                moveTo(3.5f, 19.5f)
                curveTo(4.1f, 16.2f, 6.7f, 14.4f, 10f, 14.4f)
                curveTo(11.4f, 14.4f, 12.6f, 14.7f, 13.6f, 15.3f)
            }
            strokePath {
                moveTo(18f, 13.5f)
                lineTo(18f, 19.5f)
                moveTo(15f, 16.5f)
                lineTo(21f, 16.5f)
            }
        }
    }

    /** A gear: the Settings tab. */
    val Settings: ImageVector by lazy {
        strokeIcon("Settings") {
            strokePath {
                moveTo(12f, 9.2f)
                arcTo(2.8f, 2.8f, 0f, true, true, 12f, 14.8f)
                arcTo(2.8f, 2.8f, 0f, true, true, 12f, 9.2f)
            }
            strokePath {
                moveTo(10.4f, 3.5f)
                lineTo(13.6f, 3.5f)
                lineTo(14.2f, 5.9f)
                lineTo(16.3f, 7.1f)
                lineTo(18.7f, 6.4f)
                lineTo(20.3f, 9.2f)
                lineTo(18.5f, 10.9f)
                lineTo(18.5f, 13.1f)
                lineTo(20.3f, 14.8f)
                lineTo(18.7f, 17.6f)
                lineTo(16.3f, 16.9f)
                lineTo(14.2f, 18.1f)
                lineTo(13.6f, 20.5f)
                lineTo(10.4f, 20.5f)
                lineTo(9.8f, 18.1f)
                lineTo(7.7f, 16.9f)
                lineTo(5.3f, 17.6f)
                lineTo(3.7f, 14.8f)
                lineTo(5.5f, 13.1f)
                lineTo(5.5f, 10.9f)
                lineTo(3.7f, 9.2f)
                lineTo(5.3f, 6.4f)
                lineTo(7.7f, 7.1f)
                lineTo(9.8f, 5.9f)
                close()
            }
        }
    }

    val Video: ImageVector by lazy {
        strokeIcon("Video") {
            strokePath {
                moveTo(4f, 8.5f)
                curveTo(4f, 7.4f, 4.9f, 6.5f, 6f, 6.5f)
                lineTo(13.5f, 6.5f)
                curveTo(14.6f, 6.5f, 15.5f, 7.4f, 15.5f, 8.5f)
                lineTo(15.5f, 15.5f)
                curveTo(15.5f, 16.6f, 14.6f, 17.5f, 13.5f, 17.5f)
                lineTo(6f, 17.5f)
                curveTo(4.9f, 17.5f, 4f, 16.6f, 4f, 15.5f)
                close()
            }
            strokePath {
                moveTo(15.5f, 10.3f)
                lineTo(19.6f, 7.8f)
                curveTo(20.1f, 7.5f, 20.7f, 7.9f, 20.7f, 8.5f)
                lineTo(20.7f, 15.5f)
                curveTo(20.7f, 16.1f, 20.1f, 16.5f, 19.6f, 16.2f)
                lineTo(15.5f, 13.7f)
            }
        }
    }

    val VideoOff: ImageVector by lazy {
        strokeIcon("VideoOff") {
            strokePath {
                moveTo(15.5f, 10.3f)
                lineTo(20.5f, 7.5f)
                lineTo(20.5f, 16.5f)
                lineTo(15.5f, 13.7f)
            }
            strokePath {
                moveTo(15.5f, 11f)
                lineTo(15.5f, 8.5f)
                curveTo(15.5f, 7.4f, 14.6f, 6.5f, 13.5f, 6.5f)
                lineTo(10f, 6.5f)
                moveTo(5.5f, 6.8f)
                curveTo(4.6f, 7.1f, 4f, 7.8f, 4f, 8.5f)
                lineTo(4f, 15.5f)
                curveTo(4f, 16.6f, 4.9f, 17.5f, 6f, 17.5f)
                lineTo(13.5f, 17.5f)
                curveTo(14.3f, 17.5f, 15f, 17f, 15.3f, 16.2f)
            }
            strokePath {
                moveTo(3.5f, 3.5f); lineTo(20.5f, 20.5f)
            }
        }
    }

    val Send: ImageVector by lazy {
        strokeIcon("Send") {
            fillPath {
                moveTo(20.7f, 4.3f)
                curveTo(20.4f, 4f, 19.9f, 3.9f, 19.5f, 4.1f)
                lineTo(3.9f, 10.4f)
                curveTo(3.2f, 10.7f, 3.2f, 11.7f, 4f, 12f)
                lineTo(9.8f, 14.1f)
                lineTo(11.9f, 19.9f)
                curveTo(12.2f, 20.7f, 13.2f, 20.7f, 13.5f, 20f)
                lineTo(19.9f, 4.5f)
                curveTo(20f, 4.4f, 20.8f, 4.4f, 20.7f, 4.3f)
                close()
            }
        }
    }

    val Folder: ImageVector by lazy {
        strokeIcon("Folder") {
            strokePath {
                moveTo(3.5f, 7.5f)
                curveTo(3.5f, 6.4f, 4.4f, 5.5f, 5.5f, 5.5f)
                lineTo(9.5f, 5.5f)
                lineTo(11.3f, 7.5f)
                lineTo(18.5f, 7.5f)
                curveTo(19.6f, 7.5f, 20.5f, 8.4f, 20.5f, 9.5f)
                lineTo(20.5f, 17f)
                curveTo(20.5f, 18.1f, 19.6f, 19f, 18.5f, 19f)
                lineTo(5.5f, 19f)
                curveTo(4.4f, 19f, 3.5f, 18.1f, 3.5f, 17f)
                close()
            }
        }
    }

    val Image: ImageVector by lazy {
        strokeIcon("Image") {
            strokePath {
                moveTo(4f, 6.5f)
                curveTo(4f, 5.4f, 4.9f, 4.5f, 6f, 4.5f)
                lineTo(18f, 4.5f)
                curveTo(19.1f, 4.5f, 20f, 5.4f, 20f, 6.5f)
                lineTo(20f, 17.5f)
                curveTo(20f, 18.6f, 19.1f, 19.5f, 18f, 19.5f)
                lineTo(6f, 19.5f)
                curveTo(4.9f, 19.5f, 4f, 18.6f, 4f, 17.5f)
                close()
            }
            strokePath {
                moveTo(9f, 8.5f)
                arcTo(1.2f, 1.2f, 0f, true, true, 9f, 10.9f)
                arcTo(1.2f, 1.2f, 0f, true, true, 9f, 8.5f)
            }
            strokePath {
                moveTo(4.5f, 16.5f)
                lineTo(9.2f, 12.2f)
                lineTo(12.5f, 15.2f)
                lineTo(15.5f, 12.5f)
                lineTo(19.5f, 16.5f)
            }
        }
    }

    val Waveform: ImageVector by lazy {
        strokeIcon("Waveform") {
            strokePath(1.9f) {
                moveTo(4f, 10f); lineTo(4f, 14f)
                moveTo(8f, 7f); lineTo(8f, 17f)
                moveTo(12f, 4.5f); lineTo(12f, 19.5f)
                moveTo(16f, 8f); lineTo(16f, 16f)
                moveTo(20f, 10.5f); lineTo(20f, 13.5f)
            }
        }
    }

    val PlayBox: ImageVector by lazy {
        strokeIcon("PlayBox") {
            strokePath {
                moveTo(4f, 7.5f)
                curveTo(4f, 6.4f, 4.9f, 5.5f, 6f, 5.5f)
                lineTo(18f, 5.5f)
                curveTo(19.1f, 5.5f, 20f, 6.4f, 20f, 7.5f)
                lineTo(20f, 16.5f)
                curveTo(20f, 17.6f, 19.1f, 18.5f, 18f, 18.5f)
                lineTo(6f, 18.5f)
                curveTo(4.9f, 18.5f, 4f, 17.6f, 4f, 16.5f)
                close()
            }
            fillPath {
                moveTo(10.2f, 9.2f)
                lineTo(15.2f, 12f)
                lineTo(10.2f, 14.8f)
                close()
            }
        }
    }

    val Play: ImageVector by lazy {
        strokeIcon("Play") {
            fillPath {
                moveTo(7.5f, 5.2f)
                lineTo(18.5f, 12f)
                lineTo(7.5f, 18.8f)
                close()
            }
        }
    }

    val Pause: ImageVector by lazy {
        strokeIcon("Pause") {
            fillPath {
                moveTo(6.5f, 5f); lineTo(10f, 5f); lineTo(10f, 19f); lineTo(6.5f, 19f); close()
                moveTo(14f, 5f); lineTo(17.5f, 5f); lineTo(17.5f, 19f); lineTo(14f, 19f); close()
            }
        }
    }

    val Stop: ImageVector by lazy {
        strokeIcon("Stop") {
            fillPath {
                moveTo(6.5f, 6.5f); lineTo(17.5f, 6.5f); lineTo(17.5f, 17.5f); lineTo(6.5f, 17.5f); close()
            }
        }
    }

    val Mic: ImageVector by lazy {
        strokeIcon("Mic") {
            strokePath {
                moveTo(12f, 4f)
                curveTo(10.3f, 4f, 9f, 5.3f, 9f, 7f)
                lineTo(9f, 11.5f)
                curveTo(9f, 13.2f, 10.3f, 14.5f, 12f, 14.5f)
                curveTo(13.7f, 14.5f, 15f, 13.2f, 15f, 11.5f)
                lineTo(15f, 7f)
                curveTo(15f, 5.3f, 13.7f, 4f, 12f, 4f)
                close()
            }
            strokePath {
                moveTo(6f, 11.5f)
                curveTo(6f, 14.8f, 8.7f, 17.5f, 12f, 17.5f)
                curveTo(15.3f, 17.5f, 18f, 14.8f, 18f, 11.5f)
                moveTo(12f, 17.5f); lineTo(12f, 20.5f)
                moveTo(9f, 20.5f); lineTo(15f, 20.5f)
            }
        }
    }

    val MicOff: ImageVector by lazy {
        strokeIcon("MicOff") {
            strokePath {
                moveTo(9f, 9f); lineTo(9f, 11.5f)
                curveTo(9f, 13.2f, 10.3f, 14.5f, 12f, 14.5f)
                moveTo(15f, 11.5f); lineTo(15f, 7f)
                curveTo(15f, 5.3f, 13.7f, 4f, 12f, 4f)
                curveTo(10.8f, 4f, 9.7f, 4.7f, 9.3f, 5.8f)
            }
            strokePath {
                moveTo(6f, 11.5f)
                curveTo(6f, 14.8f, 8.7f, 17.5f, 12f, 17.5f)
                curveTo(13.3f, 17.5f, 14.5f, 17.1f, 15.5f, 16.4f)
                moveTo(12f, 17.5f); lineTo(12f, 20.5f)
                moveTo(3.5f, 3.5f); lineTo(20.5f, 20.5f)
            }
        }
    }

    val Speaker: ImageVector by lazy {
        strokeIcon("Speaker") {
            strokePath {
                moveTo(4.5f, 9.5f); lineTo(8.5f, 9.5f); lineTo(13.5f, 5.5f); lineTo(13.5f, 18.5f)
                lineTo(8.5f, 14.5f); lineTo(4.5f, 14.5f); close()
            }
            strokePath {
                moveTo(16.8f, 9.2f); curveTo(18f, 10.7f, 18f, 13.3f, 16.8f, 14.8f)
                moveTo(19.2f, 6.8f); curveTo(21.4f, 9.6f, 21.4f, 14.4f, 19.2f, 17.2f)
            }
        }
    }

    val SpeakerOff: ImageVector by lazy {
        strokeIcon("SpeakerOff") {
            strokePath {
                moveTo(4.5f, 9.5f); lineTo(8.5f, 9.5f); lineTo(13.5f, 5.5f); lineTo(13.5f, 18.5f)
                lineTo(8.5f, 14.5f); lineTo(4.5f, 14.5f); close()
            }
            strokePath {
                moveTo(16.5f, 9.5f); lineTo(21.5f, 14.5f)
                moveTo(21.5f, 9.5f); lineTo(16.5f, 14.5f)
            }
        }
    }

    /** A QR code: three corner squares and a few dots. */
    val QrCode: ImageVector by lazy {
        strokeIcon("QrCode") {
            for ((x, y) in listOf(4f to 4f, 14f to 4f, 4f to 14f)) {
                strokePath {
                    moveTo(x + 1f, y); lineTo(x + 5f, y)
                    curveTo(x + 5.6f, y, x + 6f, y + 0.4f, x + 6f, y + 1f)
                    lineTo(x + 6f, y + 5f)
                    curveTo(x + 6f, y + 5.6f, x + 5.6f, y + 6f, x + 5f, y + 6f)
                    lineTo(x + 1f, y + 6f)
                    curveTo(x + 0.4f, y + 6f, x, y + 5.6f, x, y + 5f)
                    lineTo(x, y + 1f)
                    curveTo(x, y + 0.4f, x + 0.4f, y, x + 1f, y)
                    close()
                }
            }
            strokePath {
                moveTo(14f, 14f); lineTo(14f, 16.5f)
                moveTo(17f, 14f); lineTo(20f, 14f)
                moveTo(17f, 17f); lineTo(17f, 20f)
                moveTo(20f, 17f); lineTo(20f, 20f)
                moveTo(14f, 19.5f); lineTo(14f, 20f)
            }
        }
    }

    val CameraSwitch: ImageVector by lazy {
        strokeIcon("CameraSwitch") {
            strokePath {
                moveTo(7f, 8f)
                curveTo(8.5f, 5.5f, 11.8f, 4.6f, 14.8f, 5.8f)
                curveTo(16.5f, 6.5f, 17.7f, 7.8f, 18.3f, 9.4f)
                moveTo(18.5f, 6f); lineTo(18.5f, 9.5f); lineTo(15f, 9.5f)
            }
            strokePath {
                moveTo(17f, 16f)
                curveTo(15.5f, 18.5f, 12.2f, 19.4f, 9.2f, 18.2f)
                curveTo(7.5f, 17.5f, 6.3f, 16.2f, 5.7f, 14.6f)
                moveTo(5.5f, 18f); lineTo(5.5f, 14.5f); lineTo(9f, 14.5f)
            }
        }
    }

    val Reply: ImageVector by lazy {
        strokeIcon("Reply") {
            strokePath {
                moveTo(9.5f, 7f); lineTo(4.5f, 12f); lineTo(9.5f, 17f)
                moveTo(5f, 12f); lineTo(14.5f, 12f)
                curveTo(17.5f, 12f, 19.5f, 14f, 19.5f, 17f)
            }
        }
    }

    val Forward: ImageVector by lazy {
        // Two curved arrows turning up and to the right: the iOS "reply all" mark, mirrored.
        strokeIcon("Forward") {
            strokePath {
                // The arrow: its head, and a shaft that curves down to the lower left.
                moveTo(12.2f, 5.4f); lineTo(16.2f, 9.4f); lineTo(12.2f, 13.4f)
                moveTo(15.7f, 9.4f)
                curveTo(9.5f, 9.4f, 4.6f, 11.4f, 4.2f, 18.8f)
                // The second head, just ahead of the first.
                moveTo(16.4f, 5.4f); lineTo(20.4f, 9.4f); lineTo(16.4f, 13.4f)
            }
        }
    }

    val Copy: ImageVector by lazy {
        strokeIcon("Copy") {
            strokePath {
                moveTo(9f, 9f); lineTo(18.5f, 9f); lineTo(18.5f, 19.5f); lineTo(9f, 19.5f); close()
                moveTo(6f, 15f); lineTo(5.5f, 15f); lineTo(5.5f, 4.5f); lineTo(15f, 4.5f); lineTo(15f, 6f)
            }
        }
    }

    val Edit: ImageVector by lazy {
        strokeIcon("Edit") {
            strokePath {
                moveTo(14.5f, 5.5f); lineTo(18.5f, 9.5f); lineTo(8.5f, 19.5f); lineTo(4.5f, 19.5f); lineTo(4.5f, 15.5f); close()
            }
        }
    }

    val Trash: ImageVector by lazy {
        strokeIcon("Trash") {
            strokePath {
                moveTo(4.5f, 7f); lineTo(19.5f, 7f)
                moveTo(9.5f, 7f); lineTo(9.5f, 5f); lineTo(14.5f, 5f); lineTo(14.5f, 7f)
                moveTo(6.5f, 7f); lineTo(7.5f, 19.5f); lineTo(16.5f, 19.5f); lineTo(17.5f, 7f)
                moveTo(10.2f, 11f); lineTo(10.2f, 16f)
                moveTo(13.8f, 11f); lineTo(13.8f, 16f)
            }
        }
    }

    val Archive: ImageVector by lazy {
        strokeIcon("Archive") {
            strokePath {
                moveTo(4f, 5.5f); lineTo(20f, 5.5f); lineTo(20f, 9f); lineTo(4f, 9f); close()
                moveTo(5.5f, 9f); lineTo(5.5f, 18.5f); lineTo(18.5f, 18.5f); lineTo(18.5f, 9f)
                moveTo(10f, 13f); lineTo(14f, 13f)
            }
        }
    }

    val Bell: ImageVector by lazy {
        strokeIcon("Bell") {
            strokePath {
                moveTo(18f, 15.5f)
                lineTo(18f, 10.5f)
                curveTo(18f, 7.2f, 15.3f, 4.5f, 12f, 4.5f)
                curveTo(8.7f, 4.5f, 6f, 7.2f, 6f, 10.5f)
                lineTo(6f, 15.5f)
                lineTo(4.5f, 17f)
                lineTo(19.5f, 17f)
                close()
                moveTo(10f, 19.5f)
                curveTo(10.6f, 20.3f, 13.4f, 20.3f, 14f, 19.5f)
            }
        }
    }

    val BellOff: ImageVector by lazy {
        strokeIcon("BellOff") {
            strokePath {
                moveTo(6f, 10.5f); lineTo(6f, 15.5f); lineTo(4.5f, 17f); lineTo(16.5f, 17f)
                moveTo(18f, 13f); lineTo(18f, 10.5f)
                curveTo(18f, 7.2f, 15.3f, 4.5f, 12f, 4.5f)
                curveTo(10.6f, 4.5f, 9.3f, 5f, 8.2f, 5.8f)
                moveTo(3.5f, 3.5f); lineTo(20.5f, 20.5f)
            }
        }
    }

    val Shield: ImageVector by lazy {
        strokeIcon("Shield") {
            strokePath {
                moveTo(12f, 3.5f)
                lineTo(19f, 6.5f)
                lineTo(19f, 12f)
                curveTo(19f, 16.2f, 16f, 19.3f, 12f, 20.5f)
                curveTo(8f, 19.3f, 5f, 16.2f, 5f, 12f)
                lineTo(5f, 6.5f)
                close()
            }
        }
    }

    val MoreVertical: ImageVector by lazy {
        strokeIcon("MoreVertical") {
            fillPath {
                moveTo(10.4f, 5f); arcToRelative(1.6f, 1.6f, 0f, true, true, 3.2f, 0f); arcToRelative(1.6f, 1.6f, 0f, true, true, -3.2f, 0f); close()
                moveTo(10.4f, 12f); arcToRelative(1.6f, 1.6f, 0f, true, true, 3.2f, 0f); arcToRelative(1.6f, 1.6f, 0f, true, true, -3.2f, 0f); close()
                moveTo(10.4f, 19f); arcToRelative(1.6f, 1.6f, 0f, true, true, 3.2f, 0f); arcToRelative(1.6f, 1.6f, 0f, true, true, -3.2f, 0f); close()
            }
        }
    }

    val MapPin: ImageVector by lazy {
        strokeIcon("MapPin") {
            strokePath {
                moveTo(12f, 21f)
                curveTo(12f, 21f, 5f, 14.6f, 5f, 9.5f)
                curveTo(5f, 5.6f, 8.1f, 3f, 12f, 3f)
                curveTo(15.9f, 3f, 19f, 5.6f, 19f, 9.5f)
                curveTo(19f, 14.6f, 12f, 21f, 12f, 21f)
                close()
                moveTo(12f, 7f); arcToRelative(2.5f, 2.5f, 0f, true, true, 0f, 5f); arcToRelative(2.5f, 2.5f, 0f, true, true, 0f, -5f); close()
            }
        }
    }

    val Info: ImageVector by lazy {
        strokeIcon("Info") {
            strokePath {
                moveTo(12f, 3f); arcToRelative(9f, 9f, 0f, true, true, 0f, 18f); arcToRelative(9f, 9f, 0f, true, true, 0f, -18f); close()
                moveTo(12f, 11f); lineTo(12f, 16.5f)
                moveTo(12f, 7.6f); lineTo(12f, 7.8f)
            }
        }
    }

    val Star: ImageVector by lazy {
        strokeIcon("Star") {
            strokePath {
                moveTo(12f, 4.1f); lineTo(14.17f, 9.61f); lineTo(20.08f, 9.97f); lineTo(15.52f, 13.74f); lineTo(17f, 19.48f)
                lineTo(12f, 16.3f); lineTo(7f, 19.48f); lineTo(8.48f, 13.74f); lineTo(3.92f, 9.97f); lineTo(9.83f, 9.61f); close()
            }
        }
    }

    val Lock: ImageVector by lazy {
        strokeIcon("Lock") {
            strokePath {
                moveTo(6f, 10.5f); lineTo(18f, 10.5f); lineTo(18f, 19.5f); lineTo(6f, 19.5f); close()
                moveTo(8.5f, 10.5f); lineTo(8.5f, 8f)
                curveTo(8.5f, 6f, 10f, 4.5f, 12f, 4.5f)
                curveTo(14f, 4.5f, 15.5f, 6f, 15.5f, 8f)
                lineTo(15.5f, 10.5f)
            }
        }
    }

    val Block: ImageVector by lazy {
        strokeIcon("Block") {
            strokePath {
                moveTo(12f, 4f)
                arcTo(8f, 8f, 0f, true, true, 12f, 20f)
                arcTo(8f, 8f, 0f, true, true, 12f, 4f)
                moveTo(6.3f, 6.3f); lineTo(17.7f, 17.7f)
            }
        }
    }

    val Flag: ImageVector by lazy {
        strokeIcon("Flag") {
            strokePath {
                moveTo(6f, 4.5f); lineTo(6f, 20f)
                moveTo(6f, 5.5f); lineTo(18f, 5.5f); lineTo(15.5f, 9.5f); lineTo(18f, 13.5f); lineTo(6f, 13.5f)
            }
        }
    }

    val Download: ImageVector by lazy {
        strokeIcon("Download") {
            strokePath {
                moveTo(12f, 4.5f); lineTo(12f, 15.5f)
                moveTo(7.5f, 11.5f); lineTo(12f, 16f); lineTo(16.5f, 11.5f)
                moveTo(5f, 19.5f); lineTo(19f, 19.5f)
            }
        }
    }

    /** A cloud with an arrow rising into it: the chat backup. */
    val CloudUp: ImageVector by lazy {
        strokeIcon("CloudUp") {
            strokePath {
                moveTo(7.2f, 18.5f)
                curveTo(4.6f, 18.5f, 2.8f, 16.7f, 2.8f, 14.3f)
                curveTo(2.8f, 12.1f, 4.4f, 10.4f, 6.5f, 10.2f)
                curveTo(7.1f, 7.3f, 9.4f, 5.3f, 12.2f, 5.3f)
                curveTo(15.3f, 5.3f, 17.6f, 7.5f, 17.9f, 10.3f)
                curveTo(19.8f, 10.5f, 21.2f, 12.1f, 21.2f, 14.2f)
                curveTo(21.2f, 16.6f, 19.4f, 18.5f, 16.9f, 18.5f)
                moveTo(12f, 20f); lineTo(12f, 12.2f)
                moveTo(9.2f, 14.8f); lineTo(12f, 12f); lineTo(14.8f, 14.8f)
            }
        }
    }

    /** The iOS share mark: an open tray with an arrow rising out of it. */
    val Share: ImageVector by lazy {
        strokeIcon("Share") {
            strokePath {
                moveTo(12f, 3.5f); lineTo(12f, 14f)
                moveTo(8f, 7.5f); lineTo(12f, 3.5f); lineTo(16f, 7.5f)
                moveTo(8.5f, 10f); lineTo(6.5f, 10f)
                quadTo(5f, 10f, 5f, 11.5f); lineTo(5f, 19f)
                quadTo(5f, 20.5f, 6.5f, 20.5f); lineTo(17.5f, 20.5f)
                quadTo(19f, 20.5f, 19f, 19f); lineTo(19f, 11.5f)
                quadTo(19f, 10f, 17.5f, 10f); lineTo(15.5f, 10f)
            }
        }
    }

    val Refresh: ImageVector by lazy {
        strokeIcon("Refresh") {
            strokePath {
                moveTo(19f, 12f)
                arcTo(7f, 7f, 0f, true, true, 16.5f, 6.6f)
                moveTo(16.5f, 4f); lineTo(16.5f, 7.5f); lineTo(13f, 7.5f)
            }
        }
    }

    val Undo: ImageVector by lazy {
        strokeIcon("Undo") {
            strokePath {
                moveTo(9f, 14f); lineTo(4f, 9f); lineTo(9f, 4f)
                moveTo(4f, 9f); lineTo(14.5f, 9f)
                curveTo(17.5f, 9f, 20f, 11.5f, 20f, 14.5f)
                curveTo(20f, 17.5f, 17.5f, 20f, 14.5f, 20f)
                lineTo(11f, 20f)
            }
        }
    }

    val Crop: ImageVector by lazy {
        strokeIcon("Crop") {
            strokePath {
                moveTo(6f, 2f); lineTo(6f, 18f); lineTo(22f, 18f)
                moveTo(2f, 6f); lineTo(18f, 6f); lineTo(18f, 22f)
            }
        }
    }

    val Rotate: ImageVector by lazy {
        strokeIcon("Rotate") {
            strokePath {
                moveTo(5f, 12f)
                arcTo(7f, 7f, 0f, true, false, 7.5f, 6.6f)
                moveTo(7.5f, 3f); lineTo(7.5f, 6.6f); lineTo(11f, 6.6f)
            }
        }
    }

    val Eye: ImageVector by lazy {
        strokeIcon("Eye") {
            strokePath {
                moveTo(2.5f, 12f)
                curveTo(5f, 7.5f, 8.5f, 5.5f, 12f, 5.5f)
                curveTo(15.5f, 5.5f, 19f, 7.5f, 21.5f, 12f)
                curveTo(19f, 16.5f, 15.5f, 18.5f, 12f, 18.5f)
                curveTo(8.5f, 18.5f, 5f, 16.5f, 2.5f, 12f)
                close()
            }
            strokePath {
                moveTo(12f, 9.5f)
                arcTo(2.5f, 2.5f, 0f, true, true, 12f, 14.5f)
                arcTo(2.5f, 2.5f, 0f, true, true, 12f, 9.5f)
            }
        }
    }

    val EyeOff: ImageVector by lazy {
        strokeIcon("EyeOff") {
            strokePath {
                moveTo(3.5f, 3.5f); lineTo(20.5f, 20.5f)
                moveTo(9.8f, 6f); curveTo(10.5f, 5.7f, 11.2f, 5.5f, 12f, 5.5f)
                curveTo(15.5f, 5.5f, 19f, 7.5f, 21.5f, 12f)
                curveTo(20.7f, 13.5f, 19.7f, 14.8f, 18.5f, 15.8f)
                moveTo(6.3f, 7.5f); curveTo(4.8f, 8.6f, 3.5f, 10.1f, 2.5f, 12f)
                curveTo(5f, 16.5f, 8.5f, 18.5f, 12f, 18.5f)
                curveTo(13.2f, 18.5f, 14.3f, 18.2f, 15.4f, 17.7f)
            }
        }
    }

    val SignOut: ImageVector by lazy {
        strokeIcon("SignOut") {
            strokePath {
                moveTo(10f, 4.5f); lineTo(5.5f, 4.5f); lineTo(5.5f, 19.5f); lineTo(10f, 19.5f)
                moveTo(15f, 8f); lineTo(19.5f, 12f); lineTo(15f, 16f)
                moveTo(19f, 12f); lineTo(10f, 12f)
            }
        }
    }

    val CallIncoming: ImageVector by lazy {
        strokeIcon("CallIncoming") {
            strokePath {
                moveTo(17f, 7f); lineTo(7f, 17f)
                moveTo(7f, 10.5f); lineTo(7f, 17f); lineTo(13.5f, 17f)
            }
        }
    }

    val CallOutgoing: ImageVector by lazy {
        strokeIcon("CallOutgoing") {
            strokePath {
                moveTo(7f, 17f); lineTo(17f, 7f)
                moveTo(10.5f, 7f); lineTo(17f, 7f); lineTo(17f, 13.5f)
            }
        }
    }

    val AlertCircle: ImageVector by lazy {
        strokeIcon("AlertCircle") {
            strokePath {
                moveTo(12f, 4f)
                arcTo(8f, 8f, 0f, true, true, 12f, 20f)
                arcTo(8f, 8f, 0f, true, true, 12f, 4f)
                moveTo(12f, 8.5f); lineTo(12f, 12.8f)
                moveTo(12f, 15.8f); lineTo(12.01f, 15.8f)
            }
        }
    }

    /** Scissors: trim/cut a music clip in the Note music sheet. */
    val Scissors: ImageVector by lazy {
        strokeIcon("Scissors") {
            strokePath {
                moveTo(6.5f, 4.5f)
                arcTo(2.7f, 2.7f, 0f, true, true, 6.5f, 9.9f)
                arcTo(2.7f, 2.7f, 0f, true, true, 6.5f, 4.5f)
                moveTo(6.5f, 14.1f)
                arcTo(2.7f, 2.7f, 0f, true, true, 6.5f, 19.5f)
                arcTo(2.7f, 2.7f, 0f, true, true, 6.5f, 14.1f)
                moveTo(20f, 5.2f); lineTo(8.5f, 15.2f)
                moveTo(14.3f, 14.3f); lineTo(20f, 18.8f)
                moveTo(8.5f, 8.8f); lineTo(12f, 11.8f)
            }
        }
    }

    /** Artist palette: opens the Note Bubble Editor. */
    val Palette: ImageVector by lazy {
        strokeIcon("Palette") {
            strokePath {
                moveTo(12f, 3.2f)
                curveTo(7.1f, 3.2f, 3.2f, 7.1f, 3.2f, 12f)
                curveTo(3.2f, 16.9f, 7.1f, 20.8f, 12f, 20.8f)
                curveTo(13.2f, 20.8f, 14.1f, 19.9f, 14.1f, 18.8f)
                curveTo(14.1f, 18.3f, 13.9f, 17.8f, 13.6f, 17.4f)
                curveTo(13.3f, 17f, 13.5f, 16.3f, 14.1f, 16.3f)
                lineTo(16.1f, 16.3f)
                curveTo(18.7f, 16.3f, 20.8f, 14.2f, 20.8f, 11.6f)
                curveTo(20.8f, 6.9f, 16.9f, 3.2f, 12f, 3.2f)
                close()
            }
            fillPath {
                moveTo(8.3f, 10.6f)
                arcTo(1.1f, 1.1f, 0f, true, true, 6.1f, 10.6f)
                arcTo(1.1f, 1.1f, 0f, true, true, 8.3f, 10.6f); close()
                moveTo(10.8f, 7.2f)
                arcTo(1.1f, 1.1f, 0f, true, true, 8.6f, 7.2f)
                arcTo(1.1f, 1.1f, 0f, true, true, 10.8f, 7.2f); close()
                moveTo(15.2f, 7.4f)
                arcTo(1.1f, 1.1f, 0f, true, true, 13f, 7.4f)
                arcTo(1.1f, 1.1f, 0f, true, true, 15.2f, 7.4f); close()
                moveTo(17.9f, 10.7f)
                arcTo(1.1f, 1.1f, 0f, true, true, 15.7f, 10.7f)
                arcTo(1.1f, 1.1f, 0f, true, true, 17.9f, 10.7f); close()
            }
        }
    }

    /** Beamed eighth-note music icon for the Note composer. */
    val MusicNote: ImageVector by lazy {
        strokeIcon("MusicNote") {
            strokePath {
                moveTo(9.5f, 17f); lineTo(9.5f, 6.2f); lineTo(19.5f, 4.5f); lineTo(19.5f, 15.2f)
                moveTo(9.5f, 17f)
                arcTo(2.4f, 2.1f, 0f, true, true, 4.7f, 17f)
                arcTo(2.4f, 2.1f, 0f, true, true, 9.5f, 17f)
                moveTo(19.5f, 15.2f)
                arcTo(2.4f, 2.1f, 0f, true, true, 14.7f, 15.2f)
                arcTo(2.4f, 2.1f, 0f, true, true, 19.5f, 15.2f)
            }
        }
    }
    // Calls --------------------------------------------------------------------------------------------------------
    val ScreenShare: ImageVector by lazy {
        lined("ScreenShare", "M13 3H4a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-3", "M8 21h8", "M12 17v4", "M17 8l5-5", "M17 3h5v5")
    }
    val ScreenShareOff: ImageVector by lazy {
        lined("ScreenShareOff", "M13 3H4a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-3", "M8 21h8", "M12 17v4", "M22 3l-5 5", "M17 3l5 5")
    }
    val Bluetooth: ImageVector by lazy { lined("Bluetooth", "M7 7l10 10-5 5V2l5 5L7 17") }
    val Headphones: ImageVector by lazy {
        lined("Headphones", "M3 14h3a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a9 9 0 0 1 18 0v7a2 2 0 0 1-2 2h-1a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2h3")
    }
    val Ear: ImageVector by lazy {
        lined("Ear", "M6 8.5a6.5 6.5 0 1 1 13 0c0 6-6 6-6 10a3.5 3.5 0 1 1-7 0", "M15 8.5a2.5 2.5 0 0 0-5 0v1a2 2 0 1 1 0 4")
    }
    val Smile: ImageVector by lazy {
        lined("Smile", "M22 12a10 10 0 1 1-20 0a10 10 0 1 1 20 0", "M8 14s1.5 2 4 2 4-2 4-2", "M9 9h.01", "M15 9h.01")
    }
    val ChevronDown: ImageVector by lazy { lined("ChevronDown", "M6 9l6 6 6-6") }
}
