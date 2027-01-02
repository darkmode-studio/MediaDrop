import os, re, shutil

PROGUARD_RULES = """# Seal / YTDLnis proven rules (avoid obfuscation issues with reflection/JNI)
-dontobfuscate

# Keep Flutter engine & plugins
-keep class io.flutter.app.** { *; }
-keep class io.flutter.plugin.**  { *; }
-keep class io.flutter.util.**  { *; }
-keep class io.flutter.view.**  { *; }
-keep class io.flutter.**  { *; }
-keep class io.flutter.plugins.**  { *; }

# Keep MediaDrop native bridge & Instagram extractor
-keep class com.darkmodestudio.mediadrop.** { *; }

# Critical for JunkFood02/youtubedl-android initialization & zip extraction
-keep class com.yausername.** { *; }
-keep class org.apache.commons.compress.archivers.zip.** { *; }
-dontwarn com.yausername.**
-dontwarn org.apache.commons.compress.**

# OkHttp / Okio for Instagram extractor
-dontwarn okhttp3.**
-dontwarn okio.**

# Flutter deferred PlayCore references (unused in APK builds)
-dontwarn com.google.android.play.core.**
"""


def patch_gradle():
    kts_path = "android/app/build.gradle.kts"
    groovy_path = "android/app/build.gradle"
    is_kts = os.path.exists(kts_path)
    path = kts_path if is_kts else groovy_path
    with open(path, "r", encoding="utf-8") as f:
        text = f.read()

    if is_kts:
        text = re.sub(r"minSdk\s*=\s*flutter\.minSdkVersion", "minSdk = 24", text)
        text = re.sub(r"minSdk\s*=\s*\d+", "minSdk = 24", text)
    else:
        text = re.sub(r"minSdk\s*=?\s*flutter\.minSdkVersion", "minSdk 24", text)
        text = re.sub(r"minSdkVersion\s+flutter\.minSdkVersion", "minSdkVersion 24", text)

    if "useLegacyPackaging" not in text:
        pkg = (
            "\n    packaging {\n        jniLibs {\n            useLegacyPackaging = true\n        }\n    }\n"
            if is_kts
            else "\n    packagingOptions {\n        jniLibs {\n            useLegacyPackaging true\n        }\n    }\n"
        )
        text = re.sub(r"(android\s*\{)", r"\1" + pkg, text, count=1)

    if is_kts and "isMinifyEnabled" not in text:
        release_opt = (
            '        release {\n'
            '            isMinifyEnabled = true\n'
            '            isShrinkResources = true\n'
            '            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")\n'
        )
        text = re.sub(r"release\s*\{\s*", release_opt, text, count=1)
    elif (not is_kts) and "minifyEnabled" not in text:
        release_opt = (
            '        release {\n'
            '            minifyEnabled true\n'
            '            shrinkResources true\n'
            '            proguardFiles getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro"\n'
        )
        text = re.sub(r"release\s*\{\s*", release_opt, text, count=1)

    deps = (
        '\n\ndependencies {\n'
        '    implementation("io.github.junkfood02.youtubedl-android:library:0.17.3")\n'
        '    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.17.3")\n'
        '    implementation("com.squareup.okhttp3:okhttp:4.12.0")\n'
        '    testImplementation("junit:junit:4.13.2")\n'
        '}\n'
        if is_kts
        else '\n\ndependencies {\n'
        '    implementation "io.github.junkfood02.youtubedl-android:library:0.17.3"\n'
        '    implementation "io.github.junkfood02.youtubedl-android:ffmpeg:0.17.3"\n'
        '    implementation "com.squareup.okhttp3:okhttp:4.12.0"\n'
        '    testImplementation "junit:junit:4.13.2"\n'
        '}\n'
    )
    if "youtubedl-android" not in text:
        text = text + deps

    with open(path, "w", encoding="utf-8") as f:
        f.write(text)
    with open("android/app/proguard-rules.pro", "w", encoding="utf-8") as f:
        f.write(PROGUARD_RULES)
    print(f"Patched {path} and proguard-rules.pro successfully.")


def overlay():
    os.makedirs("android/app/src/main/kotlin/com/darkmodestudio/mediadrop", exist_ok=True)
    os.makedirs("android/app/src/main/res/xml", exist_ok=True)
    os.makedirs("android/app/src/main/res/drawable", exist_ok=True)
    os.makedirs("android/app/src/main/res/mipmap-anydpi-v26", exist_ok=True)
    os.makedirs("android/app/src/main/res/values", exist_ok=True)
    shutil.copy("android_custom/MainActivity.kt", "android/app/src/main/kotlin/com/darkmodestudio/mediadrop/MainActivity.kt")
    shutil.copy("android_custom/InstagramExtractor.kt", "android/app/src/main/kotlin/com/darkmodestudio/mediadrop/InstagramExtractor.kt")
    test_dir = "android/app/src/test/kotlin/com/darkmodestudio/mediadrop"
    os.makedirs(test_dir, exist_ok=True)
    shutil.copy("android_custom/test/InstagramMediaContractTest.kt", test_dir)
    shutil.copy("android_custom/InstagramLoginActivity.kt", "android/app/src/main/kotlin/com/darkmodestudio/mediadrop/InstagramLoginActivity.kt")
    shutil.copy("android_custom/AndroidManifest.xml", "android/app/src/main/AndroidManifest.xml")
    shutil.copy("android_custom/file_paths.xml", "android/app/src/main/res/xml/file_paths.xml")
    shutil.copy("android_custom/ic_launcher_foreground.xml", "android/app/src/main/res/drawable/ic_launcher_foreground.xml")
    shutil.copy("android_custom/ic_launcher.xml", "android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml")
    with open("android/app/src/main/res/values/ic_launcher_colors.xml", "w", encoding="utf-8") as f:
        f.write('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <color name="ic_launcher_background">#0078D4</color>\n</resources>\n')
    print("Overlayed custom Android files successfully.")


if __name__ == "__main__":
    overlay()
    patch_gradle()
