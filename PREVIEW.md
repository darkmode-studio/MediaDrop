# MediaDrop 1.3.0 preview

The verification workflow builds an ARM64 preview with a separate application ID, com.darkmodestudio.mediadrop.preview. Use Android 7.0 or later. Leave existing installations intact. Sign-in, preferences and history are independent. Shared media folders remain visible to both installations. The workflow does not publish releases.

## Validation

- Run the Flutter tests with the committed lockfile and Flutter 3.50.4. The preview uses path_provider_android 2.2.23 and shared_preferences_android 2.4.28 to avoid a new native build dependency.
- Compile android_custom/DownloadPolicy.kt and test/DownloadPolicyTest.kt together with kotlinc and run the test main. This exercises URL routing, the MP4 resolution cap, filename collisions and empty downloads.
- Use the verification workflow for the Android scaffold, native overlay, preview application ID, ARM64 packaging, signature and metadata checks. Builds use test signing. The local build omitted Flutter's synthetic CMake step and stripped libflutter.so with LLVM before alignment and signing.
- Before a production release, validate the original signing identity and update the release workflow to use that key. The preview certificate differs from the published 1.2.0 certificate.

## Device checks before release

1. Share a link while a different URL is on the clipboard, then edit it while Preview is loading. Only the latest URL should remain.
2. Save two files with the same title. Open each from history and verify distinct contents.
3. On Android 7–9 deny storage permission, then retry with permission granted. On newer systems check that an export failure leaves no pending media item.
4. Interrupt a mixed carousel, compare successful history rows with actual files, and check both Pictures/MediaDrop and Download/MediaDrop.
5. Exercise a link with no eligible 720p MP4. Expect an error instead of a higher-resolution fallback.

## Preview 2 (build 6)

For a Reel in Best MP4 mode, try the direct video first. Ignore cover-only results and retry with yt-dlp when the direct transfer fails. Android must find a video track with a sample before exporting a Reel. The 720p option continues to use the capped selector.

On device, try https://www.instagram.com/reel/DhOBL-7BDc8/ with Best MP4, open the saved file, check audio and playback, and verify that no cover image appears as a successful video. Repeat with a restricted Reel and check that an access failure adds no history entry.
