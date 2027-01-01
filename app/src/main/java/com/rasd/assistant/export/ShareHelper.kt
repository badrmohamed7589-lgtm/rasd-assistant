package com.rasd.assistant.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException

/**
 * مشاركة وحفظ ملفات التصدير.
 *
 * المشاركة عبر FileProvider من مجلد cache/exports (انظر res/xml/file_paths.xml)
 * حتى لا نطلب أي إذن تخزين. والحفظ الدائم عبر SAF ‏(ACTION_CREATE_DOCUMENT)
 * فيختار المستخدم مكانه بنفسه، أيضًا بلا أذونات.
 *
 * متطلبات تكامل على طبقة الواجهة/المانيفست:
 * - مزوّد FileProvider بسلطة "${'$'}{applicationId}.fileprovider" ومورد
 *   ‎@xml/file_paths‎ (يُعرَّف في AndroidManifest، خارج هذه الحزمة).
 * - مكتبة androidx.core موجودة أصلًا مع Compose/Activity؛ لا مكتبة جديدة هنا.
 */
object ShareHelper {

    /** مجلد ملفات المشاركة داخل الكاش، مطابق لـ file_paths.xml. */
    const val EXPORTS_DIR: String = "exports"

    /**
     * كتابة البايتات في الكاش ومشاركتها بمنتقي النظام.
     * يعمل من أي Context؛ يُضاف FLAG_ACTIVITY_NEW_TASK عند الحاجة.
     */
    @Throws(IOException::class)
    fun shareFile(
        context: Context,
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        chooserTitle: String = "مشاركة الملف"
    ) {
        val uri = writeToCache(context, bytes, fileName)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }

    /** كتابة ملف المشاركة في الكاش وإرجاع Uri آمن عبر FileProvider. */
    @Throws(IOException::class)
    fun writeToCache(context: Context, bytes: ByteArray, fileName: String): Uri {
        val dir = File(context.cacheDir, EXPORTS_DIR)
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, sanitizeFileName(fileName))
        file.writeBytes(bytes)
        val authority = context.packageName + ".fileprovider"
        return FileProvider.getUriForFile(context, authority, file)
    }

    /**
     * نية SAF لحفظ ملف باسم ونوع محددين. تطلقها الواجهة بـ
     * ActivityResultLauncher (أو rememberLauncherForActivityResult في Compose)،
     * ثم تمرر الـUri الراجع إلى [writeToUri] مع نفس البايتات.
     */
    fun createSaveDocumentIntent(fileName: String, mimeType: String): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType
            putExtra(Intent.EXTRA_TITLE, sanitizeFileName(fileName))
        }

    /** كتابة البايتات في Uri اختاره المستخدم عبر SAF. */
    @Throws(IOException::class)
    fun writeToUri(context: Context, uri: Uri, bytes: ByteArray) {
        val stream = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IOException("تعذّر فتح مكان الحفظ الذي اخترته.")
        stream.use { it.write(bytes) }
    }

    /** تنظيف اسم ملف من رموز المسارات والتحكم، مع إبقاء العربية كما هي. */
    fun sanitizeFileName(raw: String): String {
        val cleaned = raw
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "-")
            .trim()
            .trim('.')
        return cleaned.ifBlank { "تصدير" }
    }
}
