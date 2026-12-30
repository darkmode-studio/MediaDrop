import com.darkmodestudio.mediadrop.DownloadPolicy
import java.nio.file.Files
import java.io.File

fun main() {
    check(DownloadPolicy.instagram("https://m.instagram.com/p/ok"))
    check(!DownloadPolicy.instagram("https://notinstagram.com/p/no"))
    check(!DownloadPolicy.instagram("https://example.com/instagram.com/"))
    check(DownloadPolicy.HD.split("/").all { it.contains("height<=720") && it.contains("ext=mp4") })
    val reel = "https://www.instagram.com/reel/DhOBL-7BDc8/?cnvx=MXh5OHcwc2dwdWRpYQ=="
    check(DownloadPolicy.reelVideo(reel, "best_mp4"))
    check(DownloadPolicy.reelVideo(reel, "hd_720"))
    check(!DownloadPolicy.reelVideo(reel, "photo"))
    check(!DownloadPolicy.reelVideo(reel, "audio_mp3"))
    check(!DownloadPolicy.reelVideo(reel.replace("/reel/", "/p/"), "best_mp4"))
    check(!DownloadPolicy.reelVideo(reel.replace("www.instagram", "fakeinstagram"), "best_mp4"))
    val root = Files.createTempDirectory("mediadrop").toFile()
    try {
        val src = File(root, "source")
        val dir = File(root, "saved")
        src.writeText("one")
        val first = DownloadPolicy.copyUnique(src, dir, "photo.jpg")
        src.writeText("two")
        val second = DownloadPolicy.copyUnique(src, dir, "photo.jpg")
        check(first.readText() == "one" && second.readText() == "two")
        check(second.name == "photo (1).jpg")
        src.writeText("")
        check(runCatching { DownloadPolicy.copyUnique(src, dir, "empty.jpg") }.isFailure)
        check(dir.listFiles()!!.size == 2)
    } finally { root.deleteRecursively() }
}
