# Spritesheet and XML generator for Android

This Android project packages the existing Svelte and Rust/WebAssembly application inside an Android WebView. HTML, CSS, JavaScript, and WebAssembly assets are stored in the APK. The app does not request internet permission and does not connect to the UncertainProd website.

## Build

The recommended build route is GitHub Actions. Follow [ANDROID_BUILD.md](../../ANDROID_BUILD.md) from the repository root. It produces an `app-debug.apk` artifact without requiring Android Studio or the Android SDK on the user's PC.

For a local build, install JDK 17, Node.js/npm, Rust stable with the `wasm32-unknown-unknown` target, Binaryen, Android SDK Platform 35, and Gradle 8.9. Then run `npm ci` and `npm run build:android` from `svelte-frontend`, followed by `gradle -p android-app assembleDebug` from the repository root.

## Android integration

- Image and XML inputs use the Android system document picker.
- Generated ZIP and PNG files use the Android system save dialog.
- HTML, CSS, JavaScript, and WebAssembly are loaded from the APK.
- No internet, storage, or broad file-system permission is requested.
