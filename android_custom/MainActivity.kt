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
import java.io.IOException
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

    private fun checkReel(file: File) {
        val extractor = android.media.MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            val video = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(android.media.MediaFormat.KEY_MIME)
                    ?.startsWith("video/") == true
            } ?: throw IOException("No video track in Reel")
            extractor.selectTrack(video)
            if (extractor.sampleTime < 0) throw IOException("Empty Reel")
        } finally {
            extractor.release()
        }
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
                    "ensureStorage" -> {
                        val permission = android.Manifest.permission.WRITE_EXTERNAL_STORAGE
                        if (Build.VERSION.SDK_INT >= 29 || checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                            result.success(true)
                        } else if (storageRequest != null) {
                            result.success(false)
                        } else {
                            storageRequest = result
                            requestPermissions(arrayOf(permission), 4092)
                        }
                    }
                    "download" -> {
                        val url = call.argument<String>("url") ?: ""
                        val mode = call.argument<String>("mode") ?: "best_mp4"
                        val reel = DownloadPolicy.reelVideo(url, mode)
                        executor.execute {
                            var temporary: File? = null
                            fun staging(): File {
                                val root = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                                    ?: throw IOException("Storage unavailable")
                                val dir = File(root, "work_" + UUID.randomUUID())
                                if (!dir.mkdir()) throw IOException("Cannot create download folder")
                                temporary = dir
                                return dir
                            }
                            try {
                                // Instagram image/carousel/story/highlight/video support via Cobalt-style extractor
                                if (InstagramExtractor.isInstagramUrl(url) && mode != "audio_mp3" && !(reel && mode == "hd_720")) {
                                    emitProgress(5.0, 0L, "Extracting Instagram media...")
                                    val ig = InstagramExtractor.fetchPost(url, videoOnly = reel)
                                    if (ig != null && ig.items.isNotEmpty()) {
                                        val hasImages = ig.items.any { !it.isVideo }
                                        val isStory = InstagramExtractor.isStoryOrHighlightUrl(url)
                                        if (reel || hasImages || mode == "photo" || ig.items.size > 1 || isStory) {
                                            val workDir = staging()
                                            val savedFiles = mutableListOf<HashMap<String, Any?>>()
                                            val total = ig.items.size
                                            var failures = 0
                                            var retryReel = false
                                            ig.items.forEachIndexed { idx, item ->
                                                try {
                                                    val ext = if (item.isVideo) "mp4" else "jpg"
                                                    val tempFile = File(workDir, "Instagram_${ig.shortcode}_${idx + 1}.$ext")
                                                    emitProgress(((idx) * 100.0) / total, 0L, "Downloading item ${idx + 1}/$total...")
                                                    try {
                                                        InstagramExtractor.downloadToFile(item.url, tempFile)
                                                        if (reel) checkReel(tempFile)
                                                    } catch (e: Exception) {
                                                        if (!reel) throw e
                                                        retryReel = true
                                                        return@forEachIndexed
                                                    }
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
                                                } catch (e: Exception) {
                                                    if (total == 1) throw e
                                                    failures++
                                                    return@forEachIndexed
                                                }
                                                emitProgress(((idx + 1) * 100.0) / total, 0L, "Saved ${savedFiles.size}/$total")
                                            }
                                            if (retryReel) {
                                                workDir.deleteRecursively()
                                            } else {
                                                val first = savedFiles.firstOrNull() ?: throw IOException("No items could be saved. Check storage and connection.")
                                                mainHandler.post {
                                                    result.success(hashMapOf<String, Any?>(
                                                        "filePath" to first["filePath"],
                                                        "displayName" to first["displayName"],
                                                        "fileSizeBytes" to first["fileSizeBytes"],
                                                        "title" to ig.title,
                                                        "platform" to "Instagram",
                                                        "thumbnail" to ig.thumbnail,
                                                        "format" to first["format"],
                                                        "failedCount" to failures,
                                                        "files" to savedFiles
                                                    ))
                                                }
                                                return@execute
                                            }
                                        }
                                    }
                                }

                                // Fallback or YouTube/TikTok/X/Audio via youtubedl-android
                                if (mode == "photo") throw IOException("Instagram photos unavailable. Check the link or sign in.")
                                ensureInitialized()
                                val workDir = staging()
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
                                req.addOption("--retries", "3")
                                req.addOption("--fragment-retries", "3")
                                req.addOption("-o", "${workDir.absolutePath}/%(title).80s.%(ext)s")
                                when (mode) {
                                    "audio_mp3" -> {
                                        req.addOption("-x")
                                        req.addOption("--audio-format", "mp3")
                                        req.addOption("--audio-quality", "0")
                                    }
                                    "hd_720" -> {
                                        req.addOption("-f", DownloadPolicy.HD)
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
                                if (reel) checkReel(out)
                                val isImg = out.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp")
                                val saved = exportToPublicMedia(out, isImage = isImg)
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
                                val message = t.message ?: "Download failed"
                                val restricted = reel && listOf("login required", "rate-limit", "login page")
                                    .any { message.contains(it, ignoreCase = true) }
                                val reason = if (restricted)
                                    "Instagram limited access to this Reel. Check the link in Instagram, sign in from MediaDrop Settings, or retry later."
                                else message
                                mainHandler.post { result.error("DOWNLOAD_ERROR", reason, null) }
                            } finally {
                                runCatching { temporary?.deleteRecursively() }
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
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(source.extension.lowercase())
            ?: if (isImage) "image/jpeg" else "application/octet-stream"
        val subDir = if (isImage) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val folder = File(Environment.getExternalStoragePublicDirectory(subDir), "MediaDrop")
            val file = DownloadPolicy.copyUnique(source, folder, source.name)
            runCatching { MediaScannerConnection.scanFile(applicationContext, arrayOf(file.absolutePath), arrayOf(mime), null) }
            return file
        }

        // Retain a unique file for History and Share, which accept filesystem paths.
        val root = getExternalFilesDir(subDir) ?: throw IOException("Storage unavailable")
        val local = DownloadPolicy.copyUnique(source, File(root, "MediaDrop"), source.name)
        val resolver = applicationContext.contentResolver
        val collection = if (isImage) MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                         else MediaStore.Downloads.EXTERNAL_CONTENT_URI
        try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, local.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$subDir/MediaDrop")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values) ?: throw IOException("Cannot create public file")
            try {
                val stream = resolver.openOutputStream(uri) ?: throw IOException("Cannot open public file")
                val bytes = stream.use { out -> local.inputStream().use { it.copyTo(out) } }
                if (bytes != local.length()) throw IOException("Incomplete public file")
                val publish = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                if (resolver.update(uri, publish, null, null) != 1) throw IOException("Cannot publish file")
                return local
            } catch (e: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
        } catch (e: Throwable) {
            local.delete()
            throw e
        }
    }

    private var storageRequest: MethodChannel.Result? = null

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == 4092) {
            storageRequest?.success(results.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED)
            storageRequest = null
        }
    }
}
