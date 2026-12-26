package app.lawnchair.prime.drawer

import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.Base64
import app.lawnchair.preferences2.PreferenceManager2
import app.lawnchair.preferences2.firstCached
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.folder.FolderIcon
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.model.data.ItemInfoWithIcon
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.android.launcher3.util.ComponentKey
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/** Closed-folder artwork is independent of the folder's tap action and of app icon overrides. */
object PrimeFolderCoverMode {
    data class Cover(val item: ItemInfoWithIcon?, val drawable: Drawable?, val style: String, val scale: Float)
    data class Symbol(val id: String, val label: Int, val drawable: Int)

    // Only custom artwork is cached here, separately from Prime's fitted app icons.
    // Each folder gets a fresh Drawable backed by the same immutable bounded bitmap.
    private val artworkCache = android.util.LruCache<String, Bitmap>(12)

    val symbols = listOf(
        Symbol("folder", R.string.prime_cover_symbol_folder, R.drawable.ic_folder),
        Symbol("music", R.string.prime_cover_symbol_music, R.drawable.ic_file_music),
        Symbol("photos", R.string.prime_cover_symbol_photos, R.drawable.ic_file_image),
        Symbol("games", R.string.prime_cover_symbol_games, R.drawable.ic_game),
        Symbol("work", R.string.prime_cover_symbol_work, R.drawable.ic_file_text),
        Symbol("tools", R.string.prime_cover_symbol_tools, R.drawable.ic_general),
        Symbol("finance", R.string.prime_cover_symbol_finance, R.drawable.calculator),
        Symbol("video", R.string.prime_cover_symbol_video, R.drawable.ic_file_video),
        Symbol("phone", R.string.prime_cover_symbol_phone, R.drawable.ic_phone),
        Symbol("downloads", R.string.prime_cover_symbol_downloads, R.drawable.ic_download),
    )

    @JvmStatic
    fun resolve(icon: FolderIcon, size: Int): Cover? {
        val info = icon.mInfo ?: return null
        if (!PrimeFolderLongPressHelper.shouldHandle(icon)) return null
        val context = icon.context
        val overrides = PrimeFolderLongPressHelper.getVisualOverrides(context, info)
        val prefs = PreferenceManager2.getInstance(context)
        if (!(overrides?.coverMode ?: prefs.folderCoverMode.firstCached(prefs))) return null
        val art = overrides?.coverArt
            ?: if (overrides?.coverAppKey != null) "member" else prefs.folderCoverArt.firstCached(prefs)
        val style = overrides?.coverStyle ?: prefs.folderCoverStyle.firstCached(prefs)
        val scale = (overrides?.coverScale ?: prefs.folderCoverScale.firstCached(prefs))
            .takeIf { it.isFinite() }?.coerceIn(0.35f, 1f) ?: 1f
        val tint = overrides?.coverTint ?: prefs.folderCoverTint.firstCached(prefs)
        val candidates = info.getContents().filterIsInstance<ItemInfoWithIcon>().filter {
            (it is AppInfo || it is WorkspaceItemInfo) && it.targetComponent != null
        }
        val key = overrides?.coverAppKey
        val item = when (art) {
            "first" -> candidates.firstOrNull()
            "member" -> candidates.firstOrNull { ComponentKey(it.targetComponent, it.user).toString() == key }
            "any" -> key?.let { ComponentKey.fromString(it) }?.let {
                runCatching { Launcher.getLauncher(context).appsView.appsStore.getApp(it) as? ItemInfoWithIcon }.getOrNull()
            }
            else -> null
        }
        if (item != null) return Cover(item, null, style, scale)
        // The AllApps store may not be populated yet during startup; use the installed activity's
        // own icon until a real AppInfo is available. Do not write to the app icon cache.
        val drawable = if (art == "any" && key != null) {
            runCatching {
                val component = ComponentKey.fromString(key) ?: return@runCatching null
                context.getSystemService(LauncherApps::class.java)
                    ?.getActivityList(component.componentName.packageName, component.user)
                    ?.firstOrNull { it.componentName == component.componentName }
                    ?.getBadgedIcon(context.resources.displayMetrics.densityDpi)
            }.getOrNull()
        } else artwork(context, art, tint)
        if (drawable == null) return null
        drawable.setBounds(0, 0, size.coerceAtLeast(1), size.coerceAtLeast(1))
        return Cover(null, drawable, style, scale)
    }

    /** Decode only bounded, internally generated artwork. Missing/invalid art falls back to mosaic. */
    fun artwork(context: Context, art: String, tint: Int): Drawable? = runCatching {
        if (art.startsWith("symbol:")) {
            val symbol = symbols.firstOrNull { it.id == art.substringAfter(':') } ?: return@runCatching null
            context.getDrawable(symbol.drawable)?.mutate()?.apply { setTint(tint) }
        } else if (art.startsWith("image:") || art.startsWith("pack:")) {
            val encoded = art.substringAfter(':')
            if (encoded.length > 300_000) return@runCatching null
            artworkCache.get(encoded)?.let { return@runCatching BitmapDrawable(context.resources, it) }
            val bytes = Base64.decode(encoded, Base64.NO_WRAP)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth !in 1..192 || bounds.outHeight !in 1..192) return@runCatching null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let {
                artworkCache.put(encoded, it)
                BitmapDrawable(context.resources, it)
            }
        } else null
    }.getOrNull()

    fun importImage(context: Context, uri: Uri): String? = runCatching {
        val resolver = context.contentResolver
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            val bitmap = android.graphics.ImageDecoder.decodeBitmap(
                android.graphics.ImageDecoder.createSource(resolver, uri),
            ) { decoder, info, _ ->
                val width = info.size.width
                val height = info.size.height
                val ratio = (192f / max(width, height)).coerceAtMost(1f)
                decoder.setTargetSize((width * ratio).roundToInt().coerceAtLeast(1),
                    (height * ratio).roundToInt().coerceAtLeast(1))
                decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
            }
            return@runCatching try { encodeBitmap(bitmap, "image") } finally { bitmap.recycle() }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / sample > 384) sample *= 2
        val bitmap = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return@runCatching null
        try {
            encodeBitmap(bitmap, "image")
        } finally {
            bitmap.recycle()
        }
    }.getOrNull()

    fun snapshotDrawable(drawable: Drawable): String? = runCatching {
        val bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
        val oldBounds = android.graphics.Rect(drawable.bounds)
        try {
            val w = drawable.intrinsicWidth.coerceAtLeast(1)
            val h = drawable.intrinsicHeight.coerceAtLeast(1)
            val scale = 192f / max(w, h)
            val width = (w * scale).roundToInt().coerceAtLeast(1)
            val height = (h * scale).roundToInt().coerceAtLeast(1)
            drawable.setBounds((192-width)/2, (192-height)/2, (192-width)/2+width, (192-height)/2+height)
            drawable.draw(Canvas(bitmap))
            encodeBitmap(bitmap, "pack")
        } finally {
            drawable.setBounds(oldBounds)
            bitmap.recycle()
        }
    }.getOrNull()

    private fun encodeBitmap(bitmap: Bitmap, prefix: String): String? {
        // Fit to a transparent square; no stretching or external URI dependency.
        val output = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
        try {
            val ratio = 192f / max(bitmap.width, bitmap.height)
            val w = bitmap.width * ratio
            val h = bitmap.height * ratio
            Canvas(output).drawBitmap(bitmap, null, android.graphics.RectF((192-w)/2, (192-h)/2, (192+w)/2, (192+h)/2),
                android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG))
            val bytes = ByteArrayOutputStream()
            if (!output.compress(Bitmap.CompressFormat.PNG, 100, bytes)) return null
            return "$prefix:" + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP)
        } finally { output.recycle() }
    }
}
