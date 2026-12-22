# Tomato Gallery

<img alt="Logo" src="graphics/icon.png" width="120" />

Fully open source gallery with no ads, tracking or unnecessary permissions. Tons of cool features and customizable colors, no internet access required, made with privacy and simplicity in mind.

[Simple-Gallery](https://github.com/SimpleMobileTools/Simple-Gallery) (GPL-3.0) was my favorite FOSS gallery app until the project was sold to a shady company named ZipoApps in 2023. I forked it to keep it alive, FOSS and updated. This fork is not affiliated with Simple Mobile Tools, Fossify, or ZipoApps. Code contributions are very welcome :)

APKs are published on [GitHub Releases](https://github.com/t0ma5/tomato-gallery/releases)
- `Tomato-Gallery_<version>-FOSS-arm64-v8a.apk` (most phones)
- `Tomato-Gallery_<version>-FOSS-armeabi-v7a.apk`
- `Tomato-Gallery_<version>-FOSS-x86_64.apk` (emulators)
- `Tomato-Gallery_<version>-FOSS-universal.apk` (all included)

**Coming from the old `tomato.simple.gallery` app?** It installs as a separate app. Before you uninstall the old one, restore or empty its Recycle Bin and export its settings (Settings → Export settings), then import them here. Uninstalling it deletes its bin, tags and folder PINs.

## New features in this fork

The original Simple Gallery Pro workflow, plus a new completely FOSS editor, OCR, AVIF/JXL, motion photos, 360° panoramas, and much more. Still offline, still FOSS and GPL-3.0

**Edit**
- **Copy text (OCR)** — Viewer overflow reads printed text and numbers on a photo and copies them. On-device PaddleOCR (PP-OCRv5) engine and model files. Nothing is uploaded. This adds ~20MB extra to the apk file but it's a handy feature I wanted to have.
- **FOSS photo editor** — Crop, rotate, resize, draw, filters, tone sliders, and text/emoji stickers. Tools stack in one session. Undo last tool (up to 3). No proprietary SDK.
- **Editor stickers** — 6-column emoji grid (arrows, markers, faces) plus More for the system emoji picker.
- **Lossless JPEG rotate** — Viewer rotate/save and editor rotate-only keep original quality and size. Save as no longer crashes on EXIF write.
- **JPEG optimize** — Native jpegoptim: lossless Huffman or lossy (default 85). EXIF kept; file replaced only if smaller. Batch from the grid.
- **Video trim** — Cut a clip to a start/end range and save it next to the original. Toolbar sits below the status bar.
- **Save frame** — Grab the current video frame as a JPEG from the viewer or in-app player.
- **Collages** — CAB on 2–4 photos: side by side, stacked, or 2×2.

**Formats**
- **AVIF, JPEG XL, Ultra HDR** — Grid, viewer, and “open with”. Animated JXL plays in the viewer. Wide-color display with a settings toggle.
- **Motion photos** — Play Google Motion Photos, Samsung Live Photos, and Micro Videos; save the clip as an MP4.
- **360° and video** — OpenGL photosphere viewer (touch, pinch, gyroscope). Toolbar sits below the status bar. In-app player with speed, mute, long-press 2×, and exact seek.
- **EXIF orientation** — Viewer and region zoom honour the embedded orientation tag.
- **WebP pinch-zoom** — Animated and still WebP zoom in the viewer.

**Organize**
- **Thumbnail stays with its file** — A recycled grid cell no longer shows another file's thumbnail while the real one is still loading.
- **Stacks** — Optional RAW+JPEG, bursts, and edited copies in the grid, with a strip in the viewer.
- **Folder tree** — Grid, List, or Tree. Show hidden and Show excluded stay on until you turn them off.
- **Scroll-back** — Closing the viewer returns the grid to the photo you were on.
- **Instant favorite star** — Tap the star on a thumbnail or in the viewer; the overlay updates without a reload.
- **Show filenames** — Off by default. Settings → Thumbnails, or the label icon in a folder.
- **Clean thumbnails** — The favorite star overlay is off by default. Turn it back on in Settings → Thumbnails → File thumbnail style → Mark favorite items.
- **Darker dark theme** — Dark and Dark red backgrounds are `#111111` instead of `#2D2D2D`. Existing installs are moved over automatically.
- **Favorites only** — Overflow toggle to hide everything that is not a favorite. It is session-only, so other folders keep their photos.
- **Properties** — Works on the Favorites and Recycle Bin folders.
- **Tags** — Add or remove tags from the grid or viewer (tap × on a chip). Commas make separate tags. Search matches tag names.
- **Duplicate finder** — Scan a folder (or all) and delete extra copies. Matches are confirmed with a full SHA-256, the list shows full paths, and you pick which copy to keep. Overflow item sits above Settings.
- **Undo delete** — With the Recycle Bin on, delete moves the file at once and shows Undo instead of asking first. Deleting for good, or the last file in a folder, still asks.
- **Launcher shortcuts** — Long-press the app icon for Favorites, Search, or Recycle Bin. They wait for the app lock.
- **Widget** — Uses the system corner radius on Android 12+, with a live preview and a description in the widget picker.
- **Android Trash** — Optional MediaStore trash on Android 11+ instead of the app Recycle Bin. Favorites also write `IS_FAVORITE` when the system allows it.

**Private**
- **Locked folders** stay hidden in Favorites, Recycle Bin, widgets, Search and Show all (sub-albums too) until you unlock.
- **Strip metadata** — Remove GPS or all EXIF from photos, or when sharing (multi-select and videos too; files that cannot be stripped are skipped). Shared JPEGs also lose the hidden EXIF thumbnail, XMP, IPTC and any appended data; colors and orientation stay.
- **Select photos** — On Android 14+ the gallery works with "Select photos" access and doesn't ask again on every start. Settings → Change selected photos reopens the picker.
- **App lock on return** — Every screen asks again after the 5-minute grace period, counted from when you left the app.
- **Safe with other apps** — Other apps can't open locked folders or the Recycle Bin through the viewer, borrow the gallery's storage access through the editor, or add files to its database.

**Motion**
- **Fluid viewer** — Swipe down tracks the photo and springs closed or back. Open and back scale from the thumbnail. Viewer bars slide and keep the old gradient. Favorite, share, edit, and delete stay on the bar; the rest sit in a More sheet. Editor tools slide up from the icon that opened them. Grid tiles scale on press. Slideshow yields to a touch. Animator duration scale 0 uses fades only.
- **Video end** — A video that plays to the end does not resume at the end next time. Double-tap skip shows a short chevron.
- **Hide and unhide** — A second hide or unhide of the same file waits until the first rename finishes.

**Accessibility**
- **TalkBack** — Photos, videos and folders read their name, type, length, favorite and item count, and say when they are selected. The thumbnail favorite star has a label and a bigger tap area. Video controls (play/pause, mute, previous, next, speed, skip) are labeled.
- **TalkBack in the viewer and editor** — Viewer pages read the file name and announce the next one on swipe. The seek bar reads the time ("1:02 of 3:40"), favorite and hide say their state, and editor sliders and the active filter are labeled. Folders reorder with Move up and Move down. Viewer bar buttons have 48dp tap targets.

**No nags**
- No donation prompts.

## Build

Release APKs come from `assembleFossRelease` (local and GitHub Actions). Names:

- `Tomato-Gallery_<version>-FOSS-arm64-v8a.apk`
- `Tomato-Gallery_<version>-FOSS-armeabi-v7a.apk`
- `Tomato-Gallery_<version>-FOSS-x86_64.apk`
- `Tomato-Gallery_<version>-FOSS-universal.apk`

| Item | Value |
| --- | --- |
| App version | 1.5.1 (versionCode 107) |
| minSdk | 26 |
| targetSdk / compileSdk | 36 (Android 16) |
| JVM bytecode | 17 |
| Gradle | 9.1.0 |
| Android Gradle Plugin | 8.13.2 |
| Kotlin / KSP | 2.2.10 |
| Room | 2.8.4 |
| Local JDK | 25 (do not point Gradle at JDK 17) |
| CI JDK | Temurin 17 |
| Commons | Vendored in `Simple-Commons/` (from `SimpleMobileTools/Simple-Commons` @ `9e60e2479`, with our changes) |

Commons lives in this repo under `Simple-Commons/`, and Gradle `includeBuild`s it. Edit it there like app code. Build with `./gradlew assembleFossRelease`. Sign with gitignored `keystore.properties` and `app/keystore.jks` (GitHub secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`).

<div style="display:flex; gap:8px; flex-wrap:wrap;">
<img alt="Albums" src="fastlane/metadata/android/en-US/images/phoneScreenshots/1_en-US.jpeg" width="22%">
<img alt="Editor" src="fastlane/metadata/android/en-US/images/phoneScreenshots/2_en-US.jpeg" width="22%">
<img alt="Viewer" src="fastlane/metadata/android/en-US/images/phoneScreenshots/4_en-US.jpeg" width="22%">
<img alt="Lock" src="fastlane/metadata/android/en-US/images/phoneScreenshots/5_en-US.jpeg" width="22%">
</div>
