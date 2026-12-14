package com.darkmodestudio.mediadrop

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodChannel
import java.io.File
import java.io.FileInputStream
import java.util.UUID
import java.util.concurrent.Executors

class MainActivity : FlutterActivity() {
    private val methodChannelName = "com.darkmodestudio.mediadrop/ytdlp"
    private val progressChannelName = "com.darkmodestudio.mediadrop/ytdlp_progress"
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val igLoginRequestCode = 4091

    @Volatile
    private var initialized = false
    @Volatile
    private var lastInitError: String? = null
    private var progressSink: EventChannel.EventSink? = null
    private var pendingSharedUrl: String? = null
    private var pendingIgLoginResult: MethodChannel.Result? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        captureSharedIntent(intent)
        syncInstagramCookieFromPrefs()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        captureSharedIntent(intent)
    }

    private fun syncInstagramCookieFromPrefs() {
        val prefs = getSharedPreferences(InstagramLoginActivity.PREFS_NAME, Context.MODE_PRIVATE)
        InstagramExtractor.setSessionCookie(prefs.getString(InstagramLoginActivity.KEY_COOKIE, null))
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == igLoginRequestCode) {
            syncInstagramCookieFromPrefs()
            val cb = pendingIgLoginResult
            pendingIgLoginResult = null
            cb?.success(resultCode == Activity.RESULT_OK)
        }
    }

    private fun captureSharedIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) pendingSharedUrl = shared
        }
    }

    private fun ensureInitialized() {
        if (initialized) return
        synchronized(this) {
            if (!initialized) {
                try {
                    YoutubeDL.getInstance().init(applicationContext)
                    FFmpeg.getInstance().init(applicationContext)
                    lastInitError = null
                    initialized = true
                } catch (t: Throwable) {
                    lastInitError = t.message ?: t.javaClass.simpleName
                    throw IllegalStateException("Engine init failed: $lastInitError", t)
                }
            }
        }
    }

    private fun emitProgress(progress: Double, eta: Long, line: String) {
        mainHandler.post {
            progressSink?.success(hashMapOf("progress" to progress, "eta" to eta, "line" to line))
        }
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        EventChannel(flutterEngine.dartExecutor.binaryMessenger, progressChannelName)
            .setStreamHandler(object : EventChannel.StreamHandler {
                override fun onListen(arguments: Any?, events: EventChannel.EventSink?) { progressSink = events }
                override fun onCancel(arguments: Any?) { progressSink = null }
            })

        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, methodChannelName)
            .setMethodCallHandler { call, result ->
                when (call.method) {
                    "init" -> executor.execute {
                        try {
                            ensureInitialized()
                            mainHandler.post { result.success(true) }
                        } catch (_: Throwable) {
                            mainHandler.post { result.success(false) }
                        }
                    }
                    "getSharedUrl" -> {
                        val url = pendingSharedUrl
                        pendingSharedUrl = null
                        result.success(url)
                    }
                    "loginInstagram" -> {
                        pendingIgLoginResult?.error("CANCELLED", "Another login is already in progress", null)
                        pendingIgLoginResult = result
                        startActivityForResult(Intent(this, InstagramLoginActivity::class.java), igLoginRequestCode)
                    }
                    "getInstagramAuthStatus" -> {
                        val prefs = getSharedPreferences(InstagramLoginActivity.PREFS_NAME, Context.MODE_PRIVATE)
                        val cookie = prefs.getString(InstagramLoginActivity.KEY_COOKIE, null)
                        val userId = prefs.getString(InstagramLoginActivity.KEY_USER_ID, "") ?: ""
                        result.success(
                            hashMapOf(
                                "loggedIn" to !cookie.isNullOrBlank(),
                                "userId" to userId
                            )
                        )
                    }
                    "logoutInstagram" -> {
                        getSharedPreferences(InstagramLoginActivity.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
                        CookieManager.getInstance().removeAllCookies(null)
                        CookieManager.getInstance().flush()
                        InstagramExtractor.setSessionCookie(null)
                        result.success(true)
                    }
                    "getVersion" -> executor.execute {
                        try {
                            ensureInitialized()
                            val ver = YoutubeDL.getInstance().version(applicationContext) ?: "Unknown"
                            mainHandler.post { result.success(ver) }
                        } catch (t: Throwable) {
                            val err = lastInitError ?: t.message
                            mainHandler.post { result.success(if (err.isNullOrBlank()) "Unavailable" else "Error: $err") }
                        }
                    }
                    "updateYtDlp" -> executor.execute {
                        try {
                            ensureInitialized()
                            val st = YoutubeDL.getInstance().updateYoutubeDL(applicationContext, YoutubeDL.UpdateChannel.STABLE)
                            val msg = when (st) {
                                YoutubeDL.UpdateStatus.DONE -> "yt-dlp updated successfully"
                                YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "yt-dlp is already up to date"
                                else -> "Update check finished"
                            }
                            mainHandler.post { result.success(msg) }
                        } catch (t: Throwable) {
                            mainHandler.post { result.error("UPDATE_ERROR", t.message ?: "Update failed", null) }
                        }
                    }
                    "fetchInfo" -> {
                        val url = call.argument<String>("url") ?: ""
                        executor.execute {
                            try {
                                if (InstagramExtractor.isInstagramUrl(url)) {
                                    val ig = InstagramExtractor.fetchPost(url)
                                    if (ig != null) {
                                        val first = ig.items.first()
                                        val countNote = if (ig.items.size > 1) " (${ig.items.size} items)" else ""
                                        val payload = hashMapOf<String, Any?>(
                                            "title" to "${ig.title}$countNote",
                                            "uploader" to ig.uploader,
                                            "duration" to 0,
                                            "thumbnail" to ig.thumbnail,
                                            "extractor" to "Instagram",
                                            "ext" to if (first.isVideo) "mp4" else "jpg"
                                        )
                                        mainHandler.post { result.success(payload) }
                                        return@execute
                                    }
                                }
                                ensureInitialized()
                                val info = YoutubeDL.getInstance().getInfo(url)
                                val payload = hashMapOf<String, Any?>(
                                    "title" to (info.title ?: info.fulltitle ?: "Untitled Media"),
                                    "uploader" to (info.uploader ?: info.uploaderId ?: "Unknown"),
                                    "duration" to info.duration,
                                    "thumbnail" to (info.thumbnail ?: ""),
                                    "extractor" to (info.extractorKey ?: info.extractor ?: "Media"),
                                    "ext" to (info.ext ?: "mp4")
                                )
                                mainHandler.post { result.success(payload) }
                            } catch (t: Throwable) {
                                mainHandler.post { result.error("INFO_ERROR", t.message ?: "Info fetch failed", null) }
                            }
                        }
                    }
                    "download" -> {
                        val url = call.argument<String>("url") ?: ""
                        val mode = call.argument<String>("mode") ?: "best_mp4"
                        executor.execute {
                            try {
                                // Instagram image/carousel/story/highlight/video support via Cobalt-style extractor
                                if (InstagramExtractor.isInstagramUrl(url) && mode != "audio_mp3") {
                                    emitProgress(5.0, 0L, "Extracting Instagram media...")
                                    val ig = InstagramExtractor.fetchPost(url)
                                    if (ig != null && ig.items.isNotEmpty()) {
                                        val hasImages = ig.items.any { !it.isVideo }
                                        val isStory = InstagramExtractor.isStoryOrHighlightUrl(url)
                                        if (hasImages || mode == "photo" || ig.items.size > 1 || isStory) {
                                            val workDir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "ig_${System.currentTimeMillis()}")
                                            workDir.mkdirs()
                                            val savedFiles = mutableListOf<HashMap<String, Any?>>()
                                            val total = ig.items.size
                                            ig.items.forEachIndexed { idx, item ->
                                                val ext = if (item.isVideo) "mp4" else "jpg"
                                                val tempFile = File(workDir, "Instagram_${ig.shortcode}_${idx + 1}.$ext")
                                                emitProgress(((idx) * 100.0) / total, 0L, "Downloading item ${idx + 1}/$total...")
                                                InstagramExtractor.downloadToFile(item.url, tempFile)
                                                val exported = exportToPublicMedia(tempFile, isImage = !item.isVideo)
                                                savedFiles.add(
                                                    hashMapOf(
                                                        "filePath" to exported.absolutePath,
                                                        "displayName" to exported.name,
                                                        "fileSizeBytes" to exported.length(),
                                                        "format" to if (item.isVideo) "MP4" else "Photo",
                                                        "title" to if (total > 1) "${ig.title} (${idx + 1}/$total)" else ig.title
                                                    )
                                                )
                                                emitProgress(((idx + 1) * 100.0) / total, 0L, "Saved ${idx + 1}/$total")
                                            }
                                            workDir.deleteRecursively()
                                            val first = savedFiles.first()
                                            mainHandler.post {
                                                result.success(hashMapOf<String, Any?>(
                                                    "filePath" to first["filePath"],
                                                    "displayName" to first["displayName"],
                                                    "fileSizeBytes" to first["fileSizeBytes"],
                                                    "title" to ig.title,
                                                    "platform" to "Instagram",
                                                    "thumbnail" to ig.thumbnail,
                                                    "format" to first["format"],
                                                    "files" to savedFiles
                                                ))
                                            }
                                            return@execute
                                        }
                                    }
                                }

                                // Fallback or YouTube/TikTok/X/Audio via youtubedl-android
                                ensureInitialized()
                                val workDir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "work_${System.currentTimeMillis()}")
                                workDir.mkdirs()
                                var title = "MediaDrop_${System.currentTimeMillis()}"
                                var platform = "Media"
                                var thumbnail = ""
                                try {
                                    val info = YoutubeDL.getInstance().getInfo(url)
                                    title = info.title ?: info.fulltitle ?: title
                                    platform = info.extractorKey ?: info.extractor ?: platform
                                    thumbnail = info.thumbnail ?: ""
                                } catch (_: Throwable) {}

                                val req = YoutubeDLRequest(url)
                                req.addOption("--no-mtime")
                                req.addOption("--no-playlist")
                                req.addOption("-o", "${workDir.absolutePath}/%(title).80s.%(ext)s")
                                when (mode) {
                                    "audio_mp3" -> {
                                        req.addOption("-x")
                                        req.addOption("--audio-format", "mp3")
                                        req.addOption("--audio-quality", "0")
                                    }
                                    "hd_720" -> {
                                        req.addOption("-f", "bestvideo[height<=720][ext=mp4]+bestaudio[ext=m4a]/best[height<=720][ext=mp4]/best[height<=720]/best")
                                        req.addOption("--merge-output-format", "mp4")
                                    }
                                    else -> {
                                        req.addOption("-f", "bestvideo[ext=mp4]+bestaudio[ext=m4a]/best[ext=mp4]/best")
                                        req.addOption("--merge-output-format", "mp4")
                                    }
                                }
                                YoutubeDL.getInstance().execute(req, UUID.randomUUID().toString()) { progress, eta, line ->
                                    emitProgress(progress.toDouble(), eta, line ?: "")
                                }
                                val out = workDir.listFiles()
                                    ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                                    ?.maxByOrNull { it.length() }
                                    ?: throw IllegalStateException("No output media file produced.")
                                val isImg = out.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp")
                                val saved = exportToPublicMedia(out, isImage = isImg)
                                workDir.deleteRecursively()
                                val fmt = when {
                                    isImg -> "Photo"
                                    mode == "audio_mp3" -> "MP3"
                                    mode == "hd_720" -> "720p MP4"
                                    else -> "Best MP4"
                                }
                                mainHandler.post {
                                    result.success(hashMapOf<String, Any?>(
                                        "filePath" to saved.absolutePath,
                                        "displayName" to saved.name,
                                        "fileSizeBytes" to saved.length(),
                                        "title" to title,
                                        "platform" to platform,
                                        "thumbnail" to thumbnail,
                                        "format" to fmt,
                                        "files" to listOf(
                                            hashMapOf(
                                                "filePath" to saved.absolutePath,
                                                "displayName" to saved.name,
                                                "fileSizeBytes" to saved.length(),
                                                "format" to fmt,
                                                "title" to title
                                            )
                                        )
                                    ))
                                }
                            } catch (t: Throwable) {
                                mainHandler.post { result.error("DOWNLOAD_ERROR", t.message ?: "Download failed", null) }
                            }
                        }
                    }
                    "openFile" -> {
                        val path = call.argument<String>("path") ?: ""
                        try {
                            val file = File(path)
                            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
                            val uri: Uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                            val openIntent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, mime)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            startActivity(Intent.createChooser(openIntent, "Open with"))
                            result.success(true)
                        } catch (_: Throwable) {
                            result.success(false)
                        }
                    }
                    else -> result.notImplemented()
                }
            }
    }

    private fun exportToPublicMedia(source: File, isImage: Boolean): File {
        val ext = source.extension.lowercase()
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: if (isImage) "image/jpeg" else "application/octet-stream"
        val cleanName = source.name.replace(Regex("[^A-Za-z0-9._\\- ]"), "_")
        val subDir = if (isImage) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS
        val localDir = File(getExternalFilesDir(subDir), "MediaDrop")
        localDir.mkdirs()
        val localTarget = File(localDir, cleanName)
        source.copyTo(localTarget, overwrite = true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val resolver = applicationContext.contentResolver
                val collection = if (isImage) {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, cleanName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "$subDir/MediaDrop")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(collection, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out -> FileInputStream(localTarget).use { it.copyTo(out) } }
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }
            } catch (_: Throwable) {}
        } else {
            try {
                val pubDir = File(Environment.getExternalStoragePublicDirectory(subDir), "MediaDrop")
                pubDir.mkdirs()
                val pubFile = File(pubDir, cleanName)
                localTarget.copyTo(pubFile, overwrite = true)
                MediaScannerConnection.scanFile(applicationContext, arrayOf(pubFile.absolutePath), arrayOf(mime), null)
                return pubFile
            } catch (_: Throwable) {}
        }
        return localTarget
    }
}
