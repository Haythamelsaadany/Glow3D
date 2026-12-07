package com.technologic.glow3d

import android.content.ContentProvider
import android.content.ContentValues
import android.content.UriMatcher
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File

/** Gives WhatsApp the sticker packs (same contract as WhatsApp's official sample). */
class StickerContentProvider : ContentProvider() {

    private val matcher = UriMatcher(UriMatcher.NO_MATCH).apply {
        addURI(StickerStore.AUTHORITY, "metadata", METADATA_ALL)
        addURI(StickerStore.AUTHORITY, "metadata/*", METADATA_ONE)
        addURI(StickerStore.AUTHORITY, "stickers/*", STICKERS)
        addURI(StickerStore.AUTHORITY, "stickers_asset/*/*", ASSET)
    }

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? {
        val ctx = context ?: return null
        return when (matcher.match(uri)) {
            METADATA_ALL -> packCursor(uri, StickerPack.values().filter { it.count(ctx) > 0 })
            METADATA_ONE -> packCursor(uri, listOfNotNull(StickerPack.byId(uri.lastPathSegment)))
            STICKERS -> {
                val c = MatrixCursor(arrayOf("sticker_file_name", "sticker_emoji", "sticker_accessibility_text"))
                val pack = StickerPack.byId(uri.lastPathSegment)
                if (pack != null) {
                    for (f in pack.files(ctx)) {
                        c.addRow(arrayOf<Any>(f.name, "✨,😎", "Glow 3D sticker"))
                    }
                }
                c.setNotificationUri(ctx.contentResolver, uri)
                c
            }
            else -> null
        }
    }

    private fun packCursor(uri: Uri, packs: List<StickerPack>): Cursor {
        val ctx = context!!
        val c = MatrixCursor(
            arrayOf(
                "sticker_pack_identifier",
                "sticker_pack_name",
                "sticker_pack_publisher",
                "sticker_pack_icon",
                "android_play_store_link",
                "ios_app_download_link",
                "sticker_pack_publisher_email",
                "sticker_pack_publisher_website",
                "sticker_pack_privacy_policy_website",
                "sticker_pack_license_agreement_website",
                "image_data_version",
                "whatsapp_will_not_cache_stickers",
                "animated_sticker_pack"
            )
        )
        for (p in packs) {
            c.addRow(
                arrayOf<Any>(
                    p.id,
                    p.title,
                    StickerStore.PUBLISHER,
                    StickerStore.TRAY_FILE,
                    "", "", "", "", "", "",
                    StickerStore.dataVersion(ctx, p),
                    0,
                    if (p.animated) 1 else 0
                )
            )
        }
        c.setNotificationUri(ctx.contentResolver, uri)
        return c
    }

    override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor? {
        val ctx = context ?: return null
        if (matcher.match(uri) != ASSET) return null
        val segs = uri.pathSegments
        if (segs.size != 3) return null
        val pack = StickerPack.byId(segs[1]) ?: return null
        val name = segs[2]
        if (name.contains("/") || name.contains("..")) return null
        val f = File(pack.dir(ctx), name)
        if (!f.exists()) return null
        val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        return AssetFileDescriptor(pfd, 0, AssetFileDescriptor.UNKNOWN_LENGTH)
    }

    override fun getType(uri: Uri): String? = when (matcher.match(uri)) {
        METADATA_ALL -> "vnd.android.cursor.dir/vnd.${StickerStore.AUTHORITY}.metadata"
        METADATA_ONE -> "vnd.android.cursor.item/vnd.${StickerStore.AUTHORITY}.metadata"
        STICKERS -> "vnd.android.cursor.dir/vnd.${StickerStore.AUTHORITY}.stickers"
        ASSET -> if (uri.lastPathSegment?.endsWith(".png") == true) "image/png" else "image/webp"
        else -> null
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        private const val METADATA_ALL = 1
        private const val METADATA_ONE = 2
        private const val STICKERS = 3
        private const val ASSET = 4
    }
}
