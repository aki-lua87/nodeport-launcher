package net.akakitune87.consolelauncher.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.akakitune87.consolelauncher.HomeActivity
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 壁紙（設定 → 壁紙を選ぶ）。
 * 選んだ画像は画面サイズ程度に縮小して filesDir/wallpaper.jpg に保存する（元画像は参照しない）。
 *
 * 描き方: 背景の AGSL は SurfaceView（ウィンドウの下の層）なので、壁紙はその上の Compose の最下層に
 * 半透明で描く。「画像の上にエフェクトを WALL_FX の不透明度で重ねる」のと同じ見た目になる。
 * 背景エフェクト OFF の時は画像を不透明で描く（エフェクトは見えない）。暗さ（dim）は画像だけに掛ける（エフェクトの光は暗くしない）。
 */
object Wall {
    private const val FILE = "wallpaper.jpg"
    /** 壁紙の上に重なる背景エフェクトの強さ */
    const val WALL_FX = .4f

    fun file(act: HomeActivity) = File(act.filesDir, FILE)

    /** 選んだ画像を縮小コピー（IO スレッドで呼ぶ）。失敗したら false */
    fun save(act: HomeActivity, uri: Uri): Boolean = try {
        val dm = act.resources.displayMetrics
        val sw = minOf(dm.widthPixels, dm.heightPixels).toFloat()
        val sh = maxOf(dm.widthPixels, dm.heightPixels).toFloat()
        val src = ImageDecoder.createSource(act.contentResolver, uri)
        val bmp = ImageDecoder.decodeBitmap(src) { dec, info, _ ->
            // 画面を覆う（center-crop）のに足りる大きさまで縮小。拡大はしない
            val k = max(sw / info.size.width, sh / info.size.height).coerceAtMost(1f)
            dec.setTargetSize(max(1, (info.size.width * k).roundToInt()), max(1, (info.size.height * k).roundToInt()))
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val tmp = File(act.filesDir, "$FILE.tmp")
        tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bmp.recycle()
        tmp.renameTo(file(act))
    } catch (e: Exception) {
        Log.w(HomeActivity.TAG, "wallpaper save", e)
        false
    }

    fun load(act: HomeActivity): Bitmap? {
        val f = file(act)
        if (!f.exists()) return null
        return runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull()
    }

    fun clear(act: HomeActivity) { file(act).delete() }
}

/** 最下層の壁紙と暗さ。NodeApp の一番下に置く */
@Composable
fun WallpaperLayer(s: NodeState) {
    // wallVer が変わったら読み直す
    LaunchedEffect(s.wallVer) {
        s.wallpaper = withContext(Dispatchers.IO) { Wall.load(s.act) }?.asImageBitmap()
    }
    val img = s.wallpaper ?: return
    val fxOff = s.fx == "off"
    val k = 1f - (s.wallDim.toIntOrNull() ?: 0) / 100f
    val filter = remember(k) { if (k >= 1f) null else ColorFilter.colorMatrix(ColorMatrix().apply { setToScale(k, k, k, 1f) }) }
    Image(img, null, Modifier.fillMaxSize().graphicsLayer { alpha = if (fxOff) 1f else 1f - Wall.WALL_FX },
        contentScale = ContentScale.Crop, colorFilter = filter)
}
