package com.darkmodestudio.mediadrop

import android.app.Activity
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.media.MediaExtractor
import android.media.MediaFormat
import android.graphics.BitmapFactory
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
    private val executor = Executors.newFixedThreadPool(3)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val igLoginRequestCode = 4091

    @Volatile
    private var initialized = false
    @Volatile
    private var lastInitError: String? = null
    @Volatile
    private var activeDownloadId: String? = null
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
        setIntent(intent)
        captureSharedIntent(intent)
    }

    override fun onDestroy() {
        activeDownloadId?.let { id ->
            runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
        }
        activeDownloadId = null
        pendingIgLoginResult?.error("CANCELLED", "Activity destroyed", null)
        pendingIgLoginResult = null
        progressSink = null
        executor.shutdownNow()
        super.onDestroy()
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
                    "cancelDownload" -> {
                        val id = activeDownloadId
                        if (id != null) {
                            activeDownloadId = null
                            val ok = runCatching { YoutubeDL.getInstance().destroyProcessById(id) }.getOrDefault(false)
                            result.success(ok)
                        } else {
                            result.success(false)
                        }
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
                                if (InstagramExtractor.isAudioPageUrl(url)) {
                                    val payload = hashMapOf<String, Any?>(
                                        "title" to "Instagram audio page",
                                        "uploader" to "Instagram",
                                        "duration" to 0,
                                        "thumbnail" to "",
                                        "extractor" to "Instagram",
                                        "ext" to "audio_page",
                                        "audioPage" to true,
                                        "hasVideo" to false,
                                        "hasPhoto" to false
                                    )
                                    mainHandler.post { result.success(payload) }
                                    return@execute
                                }
                                if (InstagramExtractor.isInstagramUrl(url)) {
                                    val ig = InstagramExtractor.fetchPost(url)
                                    if (ig != null && ig.items.isNotEmpty()) {
                                        val first = ig.items.first()
                                        val largest = ig.items.filter { it.isVideo && !it.previewOnly && it.width > 0 && it.height > 0 }
                                            .maxByOrNull { it.width.toLong() * it.height }
                                        val countNote = if (ig.items.size > 1) " (${ig.items.size} items)" else ""
                                        val payload = hashMapOf<String, Any?>(
                                            "title" to "${ig.title}$countNote",
                                            "uploader" to ig.uploader,
                                            "duration" to 0,
                                            "thumbnail" to ig.thumbnail,
                                            "extractor" to "Instagram",
                                            "ext" to if (first.previewOnly) "preview" else if (first.isVideo) "mp4" else "jpg",
                                            "previewOnly" to ig.items.all { it.previewOnly },
                                            "hasVideo" to ig.items.any { it.isVideo && !it.previewOnly },
                                            "hasPhoto" to ig.items.any { !it.isVideo && !it.previewOnly },
                                            "width" to (largest?.width ?: 0),
                                            "height" to (largest?.height ?: 0),
                                            "mediaCount" to ig.items.size
                                        )
                                        mainHandler.post { result.success(payload) }
                                        return@execute
                                    }
                                }
                                ensureInitialized()
                                val info = YoutubeDL.getInstance().getInfo(url)
                                val formats = info.formats.orEmpty()
                                val videos = formats.filter { it.vcodec != "none" && it.width > 0 && it.height > 0 }
                                val largest = videos.maxByOrNull { minOf(it.width, it.height) }
                                val hasVideo = when {
                                    videos.isNotEmpty() || (info.width > 0 && info.height > 0) -> true
                                    formats.isNotEmpty() && formats.all { it.vcodec == "none" } -> false
                                    else -> null
                                }
                                val hasAudio = when {
                                    formats.any { !it.acodec.isNullOrBlank() && it.acodec != "none" } -> true
                                    formats.isNotEmpty() && formats.all { it.acodec == "none" } -> false
                                    else -> null
                                }
                                val payload = hashMapOf<String, Any?>(
                                    "title" to (info.title ?: info.fulltitle ?: "Untitled Media"),
                                    "uploader" to (info.uploader ?: info.uploaderId ?: "Unknown"),
                                    "duration" to info.duration,
                                    "thumbnail" to (info.thumbnail ?: ""),
                                    "extractor" to (info.extractorKey ?: info.extractor ?: "Media"),
                                    "ext" to (info.ext ?: "unknown"),
                                    "hasVideo" to hasVideo,
                                    "hasAudio" to hasAudio,
                                    "hasPhoto" to false,
                                    "width" to (largest?.width ?: info.width),
                                    "height" to (largest?.height ?: info.height)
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
                            var workDir: File? = null
                            var processId: String? = null
                            try {
                                if (InstagramExtractor.isAudioPageUrl(url)) {
                                    throw IllegalStateException("This is an Instagram audio catalog page, not a downloadable media file. Use a media file you have permission to use.")
                                }
                                val isAudioMode = mode == "audio_orig" || mode == "audio_mp3"
                                val isPhotoMode = mode == "photo"
                                require(mode in setOf("audio_orig", "audio_mp3", "photo", "best_mp4", "best_mkv", "hd_720")) { "Unsupported output format." }
                                if (isPhotoMode && !InstagramExtractor.isInstagramUrl(url)) {
                                    throw IllegalStateException("Photo mode is supported for Instagram posts only.")
                                }

                                // Direct Instagram extraction for photos, carousels, stories, highlights, Reels, and audio-only from Reels
                                if (InstagramExtractor.isInstagramUrl(url)) {
                                    emitProgress(5.0, 0L, "Extracting Instagram media...")
                                    val ig = InstagramExtractor.fetchPost(url, wantVideo = !isPhotoMode)
                                    val targetItems = ig?.items?.filter { !it.previewOnly && it.isVideo != isPhotoMode }.orEmpty()
                                    if (ig != null && targetItems.isNotEmpty()) {
                                        val igDir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "ig_${System.currentTimeMillis()}")
                                        igDir.mkdirs()
                                        workDir = igDir
                                        val savedFiles = mutableListOf<HashMap<String, Any?>>()
                                        val total = targetItems.size
                                        if (isAudioMode) {
                                            ensureInitialized()
                                        }
                                        targetItems.forEachIndexed { idx, item ->
                                            val ext = if (item.isVideo) "mp4" else "jpg"
                                            val tempFile = File(igDir, "Instagram_${ig.shortcode}_${idx + 1}.$ext")
                                            emitProgress(((idx) * 100.0) / total, 0L, "Downloading item ${idx + 1}/$total...")
                                            InstagramExtractor.downloadToFile(item.url, tempFile)
                                            validateMedia(tempFile, if (isPhotoMode) "photo" else "video")
                                            if (isAudioMode) validateMedia(tempFile, "audio")

                                            if (isAudioMode) {
                                                emitProgress(((idx + 0.5) * 100.0) / total, 0L, "Extracting audio ${idx + 1}/$total...")
                                                val audioExt = if (mode == "audio_mp3") "mp3" else "m4a"
                                                val audioFile = File(igDir, "Instagram_${ig.shortcode}_${idx + 1}.$audioExt")
                                                val ytdlFfmpegDir = File(noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr")
                                                val unpackedBin = File(ytdlFfmpegDir, "bin/ffmpeg")
                                                val unpackedLibDir = File(ytdlFfmpegDir, "lib")
                                                val nativeLibDir = applicationInfo.nativeLibraryDir
                                                val nativeFfmpeg = File(nativeLibDir, "libffmpeg.so")
                                                val ffmpegBin = when {
                                                    unpackedBin.exists() && unpackedBin.canExecute() -> unpackedBin
                                                    nativeFfmpeg.exists() -> nativeFfmpeg
                                                    else -> throw IllegalStateException("FFmpeg binary missing on device.")
                                                }
                                                val ldPath = buildList {
                                                    if (unpackedLibDir.exists()) add(unpackedLibDir.absolutePath)
                                                    add(nativeLibDir)
                                                    System.getenv("LD_LIBRARY_PATH")?.takeIf { it.isNotBlank() }?.let { add(it) }
                                                }.joinToString(":")

                                                fun runFfmpeg(cmdArgs: List<String>): Pair<Int, String> {
                                                    val pb = ProcessBuilder(cmdArgs).redirectErrorStream(true)
                                                    pb.environment()["LD_LIBRARY_PATH"] = ldPath
                                                    val proc = pb.start()
                                                    val outText = proc.inputStream.bufferedReader().use { it.readText() }
                                                    val code = proc.waitFor()
                                                    return code to outText
                                                }

                                                val primaryArgs = if (mode == "audio_mp3") {
                                                    listOf(ffmpegBin.absolutePath, "-y", "-hide_banner", "-loglevel", "error", "-i", tempFile.absolutePath, "-map", "0:a:0", "-vn", "-c:a", "libmp3lame", "-q:a", "0", audioFile.absolutePath)
                                                } else {
                                                    listOf(ffmpegBin.absolutePath, "-y", "-hide_banner", "-loglevel", "error", "-i", tempFile.absolutePath, "-map", "0:a:0", "-vn", "-c:a", "copy", audioFile.absolutePath)
                                                }
                                                var (exit, ffOut) = runFfmpeg(primaryArgs)
                                                if ((exit != 0 || !audioFile.exists() || audioFile.length() == 0L) && mode == "audio_mp3") {
                                                    // Fallback for builds without libmp3lame flag requirement
                                                    val retry = runFfmpeg(listOf(ffmpegBin.absolutePath, "-y", "-hide_banner", "-loglevel", "error", "-i", tempFile.absolutePath, "-map", "0:a:0", "-vn", "-ar", "44100", "-b:a", "192k", audioFile.absolutePath))
                                                    exit = retry.first
                                                    ffOut = retry.second
                                                } else if ((exit != 0 || !audioFile.exists() || audioFile.length() == 0L) && mode == "audio_orig") {
                                                    val retry = runFfmpeg(listOf(ffmpegBin.absolutePath, "-y", "-hide_banner", "-loglevel", "error", "-i", tempFile.absolutePath, "-map", "0:a:0", "-vn", "-c:a", "aac", "-b:a", "192k", audioFile.absolutePath))
                                                    exit = retry.first
                                                    ffOut = retry.second
                                                }
                                                if (exit != 0 || !audioFile.exists() || audioFile.length() == 0L) {
                                                    val detail = ffOut.trim().lineSequence().lastOrNull()?.take(180) ?: "exit $exit"
                                                    throw IllegalStateException("Audio extraction failed: $detail")
                                                }
                                                validateMedia(audioFile, "audio")
                                                val exported = exportToPublicMedia(audioFile, isImage = false)
                                                val audioLabel = if (mode == "audio_mp3") "MP3" else "Audio (M4A)"
                                                savedFiles.add(
                                                    hashMapOf(
                                                        "filePath" to exported.absolutePath,
                                                        "displayName" to exported.name,
                                                        "fileSizeBytes" to exported.length(),
                                                        "format" to audioLabel,
                                                        "title" to if (total > 1) "${ig.title} (${idx + 1}/$total)" else ig.title
                                                    )
                                                )
                                            } else {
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
                                            }
                                            emitProgress(((idx + 1) * 100.0) / total, 0L, "Saved ${idx + 1}/$total")
                                        }
                                        val first = savedFiles.first()
                                        val hasPhoto = !isAudioMode && targetItems.any { !it.isVideo }
                                        val hasVideo = !isAudioMode && targetItems.any { it.isVideo }
                                        mainHandler.post {
                                            result.success(hashMapOf<String, Any?>(
                                                "filePath" to first["filePath"],
                                                "displayName" to first["displayName"],
                                                "fileSizeBytes" to first["fileSizeBytes"],
                                                "title" to ig.title,
                                                "platform" to "Instagram",
                                                "thumbnail" to ig.thumbnail,
                                                "format" to first["format"],
                                                "hasPhoto" to hasPhoto,
                                                "hasVideo" to hasVideo,
                                                "files" to savedFiles
                                            ))
                                        }
                                        return@execute
                                    }
                                    if (isPhotoMode || InstagramExtractor.isStoryOrHighlightUrl(url)) {
                                        throw IllegalStateException("No verified ${if (isPhotoMode) "photo" else "video"} available for this Instagram link. A cover is only a preview.")
                                    }
                                }

                                // Fallback or YouTube/TikTok/X/Audio via youtubedl-android
                                ensureInitialized()
                                val ytDir = File(getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "work_${System.currentTimeMillis()}")
                                ytDir.mkdirs()
                                workDir = ytDir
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
                                req.addOption("-o", "${ytDir.absolutePath}/%(title).80s.%(ext)s")
                                when (mode) {
                                    "audio_orig" -> {
                                        req.addOption("-f", "bestaudio/best")
                                        req.addOption("-x")
                                        req.addOption("--audio-format", "best")
                                        req.addOption("--embed-metadata")
                                        req.addOption("--embed-thumbnail")
                                    }
                                    "audio_mp3" -> {
                                        req.addOption("-f", "bestaudio/best")
                                        req.addOption("-x")
                                        req.addOption("--audio-format", "mp3")
                                        req.addOption("--audio-quality", "0")
                                        req.addOption("--embed-metadata")
                                        req.addOption("--embed-thumbnail")
                                    }
                                    "best_mkv" -> {
                                        req.addOption("-f", "bestvideo+bestaudio/best")
                                        req.addOption("--merge-output-format", "mkv")
                                        req.addOption("--embed-metadata")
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
                                processId = UUID.randomUUID().toString()
                                activeDownloadId = processId
                                YoutubeDL.getInstance().execute(req, processId) { progress, eta, line ->
                                    emitProgress(progress.toDouble(), eta, line ?: "")
                                }
                                val kind = if (isAudioMode) "audio" else "video"
                                val allowed = if (isAudioMode) setOf("m4a", "mp3", "opus", "ogg", "aac", "flac", "wav", "webm") else setOf("mp4", "mkv", "webm", "mov", "3gp")
                                val out = ytDir.listFiles().orEmpty()
                                    .filter { it.isFile && it.length() > 0 && it.extension.lowercase() in allowed }
                                    .sortedByDescending { it.length() }
                                    .firstOrNull { runCatching { validateMedia(it, kind); true }.getOrDefault(false) }
                                    ?: throw IllegalStateException("No verified $kind file was produced. Preview images are not downloads.")
                                val isImg = false
                                val saved = exportToPublicMedia(out, isImage = isImg)
                                val outExt = out.extension.lowercase()
                                val fmt = when {
                                    isImg -> "Photo"
                                    mode == "audio_orig" -> "Audio (${outExt.uppercase()})"
                                    mode == "audio_mp3" -> "MP3"
                                    mode == "best_mkv" -> "Original (${outExt.uppercase()})"
                                    mode == "hd_720" -> outExt.uppercase()
                                    else -> outExt.uppercase()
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
                                        "hasPhoto" to isImg,
                                        "hasVideo" to (!isAudioMode && !isImg),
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
                            } finally {
                                if (processId != null && activeDownloadId == processId) {
                                    activeDownloadId = null
                                }
                                workDir?.deleteRecursively()
                            }
                        }
                    }
                    "openFile" -> {
                        val path = call.argument<String>("path") ?: ""
                        try {
                            val file = File(path)
                            if (!file.exists()) {
                                result.success(false)
                                return@setMethodCallHandler
                            }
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

    private fun validateMedia(file: File, kind: String) {
        require(file.isFile && file.length() > 0L) { "No media bytes were received." }
        if (kind == "photo") {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0 && bounds.outMimeType?.startsWith("image/") == true) { "The response is not a valid image." }
            return
        }
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            var video = false
            var audio = false
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("video/")) video = true
                if (mime.startsWith("audio/")) audio = true
            }
            require(if (kind == "audio") audio else video) {
                if (kind == "audio") "The retrieved media has no readable audio track. Audio can be unavailable even when the original plays sound." else "The retrieved file has no readable video track."
            }
        } catch (e: Exception) {
            throw IllegalStateException("Unable to verify $kind: ${e.message ?: "Invalid media"}", e)
        } finally {
            extractor.release()
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        val candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var idx = 1
        while (true) {
            val next = File(dir, "${base}_$idx$ext")
            if (!next.exists()) return next
            idx++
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
        val localTarget = uniqueFile(localDir, cleanName)
        source.copyTo(localTarget, overwrite = false)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = applicationContext.contentResolver
            val collection = if (isImage) {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Downloads.EXTERNAL_CONTENT_URI
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, localTarget.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$subDir/MediaDrop")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values) ?: run {
                localTarget.delete()
                throw IllegalStateException("Failed to create MediaStore entry for ${localTarget.name}")
            }
            try {
                val out = resolver.openOutputStream(uri)
                    ?: throw IllegalStateException("Failed to open MediaStore output stream for ${localTarget.name}")
                out.use { stream -> FileInputStream(localTarget).use { it.copyTo(stream) } }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                check(resolver.update(uri, values, null, null) == 1) { "Unable to finalize saved media." }
            } catch (t: Throwable) {
                runCatching { resolver.delete(uri, null, null) }
                localTarget.delete()
                throw IllegalStateException("Failed to save to $subDir/MediaDrop: ${t.message}", t)
            }
        } else {
            val pubDir = File(Environment.getExternalStoragePublicDirectory(subDir), "MediaDrop")
            pubDir.mkdirs()
            val pubFile = uniqueFile(pubDir, cleanName)
            source.copyTo(pubFile, overwrite = false)
            localTarget.delete()
            MediaScannerConnection.scanFile(applicationContext, arrayOf(pubFile.absolutePath), arrayOf(mime), null)
            return pubFile
        }
        return localTarget
    }
}
