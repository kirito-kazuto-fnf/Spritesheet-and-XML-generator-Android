# Spritesheet and XML generator Android build

The `android-app` project wraps the existing Svelte and Rust/WebAssembly application in an Android WebView. Its HTML, CSS, JavaScript, and WebAssembly files are copied into the APK, so the app does not need the UncertainProd website or an internet connection at runtime.

## Build with GitHub Actions

The repository includes `.github/workflows/build-android.yml`.

1. Put the contents of this project folder at the root of a GitHub repository, including the hidden `.github` folder.
2. Open the repository's **Actions** tab and enable Actions if GitHub asks.
3. Select **Build Spritesheet and XML generator Android APK** and choose **Run workflow**. A push that changes the app source also starts a build.
4. When the workflow finishes successfully, open the run and download the `Spritesheet-and-XML-generator-Android-debug` artifact. The APK is inside the downloaded artifact ZIP.

GitHub Actions prepares Node.js, Rust, Java, Gradle, the Android SDK, and the WebAssembly optimizer in the cloud. The existing npm lockfile already includes Binaryen through the Rust Rollup plugin. Nothing from this build toolchain needs to be installed on the user's PC.

## Build locally

Requirements:

- JDK 17
- Node.js and npm
- Rust stable with the `wasm32-unknown-unknown` target
- Android SDK Platform 35
- Gradle 8.9

Install the Rust target:

```bash
rustup target add wasm32-unknown-unknown
```

From `svelte-frontend`, run:

```bash
npm ci
npm run build:android
```

Then build the APK from the project root:

```bash
gradle -p android-app assembleDebug
```

The debug APK is created at `android-app/app/build/outputs/apk/debug/app-debug.apk`.

## Offline behavior

- The WebView loads the app from assets bundled in the APK using `WebViewAssetLoader`.
- The Rust/WebAssembly module is bundled locally and processed on the device.
- Image and XML inputs use Android's system document picker.
- Generated ZIP and PNG files use Android's system save dialog.
- Spritesheet generation, image processing, and XML generation work offline.
- The optional App Update checker uses the Android `INTERNET` permission to query public GitHub Releases. Without a connection, the rest of the app remains usable.
- No broad storage permission is requested.

## App version and releases

Set `appVersionName` in `android-app/app/build.gradle.kts` before preparing a release. Use a three-part version such as `1.0.1`; the Android `versionCode` is derived from the version automatically. Create a matching GitHub Release tag, such as `v1.0.1`, and attach the APK as a `.apk` release asset. The app checks all published stable releases, compares their semantic versions, and uses the APK asset when one is available. If no APK is attached, **Update now** opens the release page.

Android only accepts an in-place update when the new APK is signed with the same signing certificate as the installed APK. For reliable future updates, publish APKs signed with a persistent signing key; do not assume that independently generated debug builds use the same key.

## Android TV launcher

The Android application includes a 320 x 180 TV launcher banner at
`android-app/app/src/main/res/drawable-nodpi/tv_banner.png`. The manifest exposes
both the regular Android launcher entry and the `LEANBACK_LAUNCHER` entry, while
keeping touchscreen hardware optional so the same APK can be installed on phones
and Android TV devices.
