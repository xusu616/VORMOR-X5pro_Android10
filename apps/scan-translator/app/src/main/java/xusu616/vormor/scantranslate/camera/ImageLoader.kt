package xusu616.vormor.scantranslate.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import kotlin.math.max

/** Loads bounded images without reading a full-size bitmap into memory first. */
object ImageLoader {
    const val MAX_EDGE = 1600

    fun load(context: Context, uri: Uri): Bitmap {
        return loadFrom {
            context.contentResolver.openInputStream(uri)
                ?: throw IOException("无法打开所选图片")
        }
    }

    fun loadFile(path: String): Bitmap {
        val file = File(path)
        if (!file.isFile) throw IOException("图片文件不存在")
        return loadFrom { FileInputStream(file) }
    }

    private fun loadFrom(open: () -> InputStream): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("文件不是可识别的图片")
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bitmap = open().use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IOException("图片解码失败")

        // API29's platform ExifInterface supports JPEG, HEIF and RAW formats,
        // but not PNG/WebP/GIF EXIF. These formats use their decoded pixel order.
        val mime = bounds.outMimeType
        val hasPlatformExif = mime == "image/jpeg" || mime == "image/heif" ||
            mime == "image/heic" || (mime != null && mime.startsWith("image/x-"))
        val orientation = try {
            if (hasPlatformExif) {
                open().use {
                    ExifInterface(it).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                    )
                }
            } else {
                ExifInterface.ORIENTATION_NORMAL
            }
        } catch (failure: IOException) {
            bitmap.recycle()
            throw IOException("无法读取图片方向信息", failure)
        } catch (failure: SecurityException) {
            bitmap.recycle()
            throw SecurityException("读取图片方向时访问权限失效", failure)
        }
        return orient(bitmap, orientation)
    }

    private fun sampleSize(width: Int, height: Int): Int {
        var sample = 1
        while ((max(width, height).toLong() + sample - 1) / sample > MAX_EDGE) sample *= 2
        return sample
    }

    private fun orient(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_UNDEFINED, ExifInterface.ORIENTATION_NORMAL -> return bitmap
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            else -> {
                bitmap.recycle()
                throw IOException("图片包含无效的 EXIF 方向：$orientation")
            }
        }
        val result = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (result !== bitmap) bitmap.recycle()
        return result
    }

    internal fun rotate(bitmap: Bitmap, degrees: Int): Bitmap {
        if (degrees == 0) return bitmap
        val matrix = Matrix().apply { setRotate(degrees.toFloat()) }
        val result = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (result !== bitmap) bitmap.recycle()
        return result
    }
}

