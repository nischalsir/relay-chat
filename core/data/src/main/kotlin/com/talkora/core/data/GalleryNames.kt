package com.talkora.core.data

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * The name a photo or video gets when Relay puts it in the gallery: "Relay_IMG_20261215_091900.jpg" or
 * "Relay_VID_….mp4", never the name it had on the sender's phone. Documents keep their own names.
 */
internal object GalleryNames {
    private val stamp = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")

    fun isPicture(mimeType: String) = mimeType.startsWith("image/") || mimeType.startsWith("video/")

    fun fresh(mimeType: String, originalName: String, at: LocalDateTime = LocalDateTime.now()): String {
        val video = mimeType.startsWith("video/")
        val ext = originalName.substringAfterLast('.', "").lowercase().takeIf { it.matches(Regex("[a-z0-9]{2,5}")) }
            ?: android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
            ?: if (video) "mp4" else "jpg"
        return "Relay_${if (video) "VID" else "IMG"}_${stamp.format(at)}.$ext"
    }
}
