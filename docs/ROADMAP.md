# Roadmap

Open maintenance items, merged on 2026-12-24 from the audits of 12.09, 24.10 and 06.12.2026. Codes in brackets are the ids of the 06.12 audit.
Remove an item when it is done. Line numbers are left out on purpose: search for the names.

## Watch after 1.5.1

The build was tried on one phone and worked. These points were not confirmed one by one:

- Overflow menus: position, width, and rows with checkboxes, under a normal bar and under the search bar. The offsets assume a 64dp bar.
- Android 10 (API 29): albums fill after a fresh install.
- Video: sound focus, unplugging headphones, swiping away from a playing video and back.
- Selecting photos while a scan is running.
- The five editor filters look as before.

## Bugs and privacy

- **Recents** shows thumbnails of locked folders after the grace period. `setRecentsScreenshotEnabled(false)` in `SimpleActivity` while a lock is on. [S6]
- **Boot receiver** still lists the spoofable `QUICKBOOT_POWERON`; the code ignores it, so drop it from the manifest. [S5]
- **Strip metadata on share**: check the share of an image opened from another app, and XMP in PNG and WebP. Videos can't be shared at all while it is on. [C5]
- **Text field colors**: `MyTextInputLayout` uses reflection on private fields that R8 may rename. Use the public setters. [C6]
- **`MediaActivity.mMedia`** is static, changed on background threads and read on the main thread. [C7]
- **Fetch tasks** are not stopped in `MediaActivity.onDestroy`, and `ViewPagerActivity` never cancels its own. [F5]
- **Permission callbacks** in `BaseSimpleActivity` are static and leak activities. [F6]
- **Widget** works on a bare thread without `goAsync()`. [F8]
- **Location permission** is asked on every launch. Ask on the first use of the map instead, and use `setRequireOriginal`.

## Speed

- `lastModifieds` and `dateTakens` are cloned per folder in `MediaFetcher`. [F2]
- Grid thumbnails load with the application context, so they don't stop with the screen. [F7]
- `checkHideBtnVisibility` looks for `.nomedia` on the main thread on every selection change. [F9]
- StrictMode in debug builds would show the rest.

## Toolchain

- **Jetifier has to stay for now.** Not only the old filter library needed it: PatternLockView (the pattern lock) and Picasso 2.71828 still use `android.support`. Replace both first.
- **AGP 9** then needs KSP 2.3.6 or newer and no `kotlin.android` plugin. compileSdk 37 needs AGP 9.1 and Gradle 9.3.1.
- **Commons** is behind the app: compileSdk 34 (app 36), minSdk 23 (app 26), alpha versions of lifecycle, biometric, Compose and Material 3. Raise them with a build at hand: newer SDKs change nullability.
- **R8** keeps all app and Commons classes. Narrow the rules only with a release build to test.
- **JitPack** is open to every group. Limit it to `com.github.*` and add dependency verification.
- **Room schema**: the first build writes `app/schemas/.../11.json`. Commit it, and commit each new version with its migration.

## Translations

- `locale_config.xml` uses folder names (`zh-rCN`) instead of language tags and has a typo (`zk-rTW`), so the Android 13 language picker is wrong. `generateLocaleConfig` can replace it.
- Most languages lack the strings added by this fork (collage, tags, duplicates, editor, copy text).

## Tests that are still missing

- Select all and delete on a very big folder removes exactly the selected files.
- Favorites survive a failed fetch.

## Not worth it now

- Moving to Compose, Hilt or feature modules: high risk, nothing for the user.
- Splitting `EditActivity` or `ViewPagerActivity` only because they are long.
- Rewriting git history to drop old screenshots: it breaks every clone and link.

## Upstream

Simple Mobile Tools is quiet. [Fossify Gallery](https://github.com/FossifyOrg/Gallery/pulls) is active. Last checked: 2026-12-24.
Ported: the idea of #1037 (filters without the native library) and #1222 (guarded GPS reads).
