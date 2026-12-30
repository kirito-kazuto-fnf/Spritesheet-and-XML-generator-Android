package com.uncertainproductions.saxmlg

import android.app.AlertDialog
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.util.Base64InputStream
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : ComponentActivity() {
    private companion object {
        const val MIN_SUPPORTED_WEBVIEW_MAJOR = 96
    }

    private lateinit var webView: WebView
    private lateinit var filePickerLauncher: ActivityResultLauncher<Intent>
    private lateinit var fileSaveLauncher: ActivityResultLauncher<Intent>
    private var pendingFileCallback: android.webkit.ValueCallback<Array<Uri>>? = null
    private var pendingBase64: String? = null
    private var pendingFilename = "output.zip"
    private var pendingApkUrl: String? = null
    private var pendingInstallUri: Uri? = null
    private var activeUpdateDownloadId = -1L
    private var downloadReceiverRegistered = false

    private val updateDownloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val completedId = intent?.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L) ?: -1L
            if (completedId != activeUpdateDownloadId) return

            activeUpdateDownloadId = -1L
            val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            val query = DownloadManager.Query().setFilterById(completedId)
            val downloadSucceeded = manager.query(query).use { cursor ->
                cursor != null && cursor.moveToFirst() &&
                    cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL
            }
            val downloadedUri = if (downloadSucceeded) manager.getUriForDownloadedFile(completedId) else null
            if (downloadedUri == null) {
                Toast.makeText(this@MainActivity, "The update download failed.", Toast.LENGTH_LONG).show()
                return
            }

            pendingInstallUri = downloadedUri
            installDownloadedUpdateWhenAllowed()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (!checkWebViewCompatibility()) return

        filePickerLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = pendingFileCallback
            pendingFileCallback = null
            if (callback != null) {
                val data = result.data
                val uris = ArrayList<Uri>()
                if (result.resultCode == RESULT_OK && data != null) {
                    data.clipData?.let { clip ->
                        for (index in 0 until clip.itemCount) {
                            clip.getItemAt(index).uri?.let { uris.add(it) }
                        }
                    }
                    if (uris.isEmpty()) data.data?.let { uris.add(it) }
                }
                callback.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
            }
        }

        fileSaveLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val encoded = pendingBase64
            pendingBase64 = null
            if (result.resultCode == RESULT_OK && result.data?.data != null && encoded != null) {
                writeOutput(result.data!!.data!!, encoded)
            } else if (encoded != null) {
                Toast.makeText(this, "Save cancelled", Toast.LENGTH_SHORT).show()
            }
        }

        ContextCompat.registerReceiver(
            this,
            updateDownloadReceiver,
            IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_EXPORTED
        )
        downloadReceiverRegistered = true

        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        webView = WebView(this)
        ViewCompat.setOnApplyWindowInsetsListener(webView) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(systemBars.left, systemBars.top, systemBars.right, systemBars.bottom)
            insets
        }
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.allowFileAccess = false
        webView.settings.allowContentAccess = true
        webView.settings.javaScriptCanOpenWindowsAutomatically = false
        webView.settings.setSupportMultipleWindows(false)
        webView.settings.setSupportZoom(true)
        webView.settings.builtInZoomControls = true
        webView.settings.displayZoomControls = false
        webView.settings.useWideViewPort = true
        webView.settings.loadWithOverviewMode = true
        webView.settings.textZoom = 100
        webView.addJavascriptInterface(AndroidBridge(), "SAXMLGAndroid")

        val assetHandler = WebViewAssetLoader.AssetsPathHandler(this)
        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/", object : WebViewAssetLoader.PathHandler {
                override fun handle(path: String): WebResourceResponse? {
                    if (path.endsWith(".wasm", ignoreCase = true)) {
                        return try {
                            WebResourceResponse("application/wasm", null, assets.open(path))
                        } catch (_: Exception) {
                            null
                        }
                    }
                    return assetHandler.handle(path)
                }
            })
            .build()

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ) = assetLoader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                return request.url.host != "appassets.androidplatform.net"
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView,
                filePathCallback: android.webkit.ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                pendingFileCallback?.onReceiveValue(null)
                pendingFileCallback = filePathCallback
                return try {
                    val intent = fileChooserParams.createIntent().apply {
                        if (fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        }
                    }
                    filePickerLauncher.launch(intent)
                    true
                } catch (_: Exception) {
                    pendingFileCallback = null
                    filePathCallback.onReceiveValue(null)
                    false
                }
            }
        }

        setContentView(webView)
        webView.loadUrl("https://appassets.androidplatform.net/index.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) webView.goBack() else finish()
            }
        })
    }


    private fun checkWebViewCompatibility(): Boolean {
        val provider = try {
            WebViewCompat.getCurrentWebViewPackage(this)
        } catch (_: Exception) {
            null
        }
        val versionName = provider?.versionName.orEmpty()
        val majorVersion = Regex("""^\s*(\d+)""")
            .find(versionName)
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()

        if (majorVersion != null && majorVersion >= MIN_SUPPORTED_WEBVIEW_MAJOR) {
            return true
        }

        showWebViewCompatibilityDialog(provider?.packageName ?: "Unknown", versionName.ifBlank { "Unknown" })
        return false
    }

    private fun showWebViewCompatibilityDialog(providerName: String, versionName: String) {
        val message = """
            Spritesheet and XML generator requires Android System WebView 96 or newer to run its WebAssembly engine.

            Detected provider: $providerName
            Installed version: $versionName
            Recommended version: 96 or newer

            Update Android System WebView and reopen the application.
        """.trimIndent()

        AlertDialog.Builder(this)
            .setTitle("Incompatible WebView")
            .setMessage(message)
            .setPositiveButton("Update WebView") { _, _ -> openWebViewUpdatePage() }
            .setNegativeButton("Close application") { _, _ -> finish() }
            .setCancelable(false)
            .show()
    }

    private fun openWebViewUpdatePage() {
        val marketUri = Uri.parse("market://search?q=Android%20System%20WebView&c=apps")
        val webUri = Uri.parse("https://play.google.com/store/search?q=Android%20System%20WebView&c=apps")
        try {
            startActivity(Intent(Intent.ACTION_VIEW, marketUri))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, webUri))
            } catch (_: Exception) {
            }
        }
        finish()
    }

    override fun onResume() {
        super.onResume()
        startPendingUpdateActions()
    }

    private fun startPendingUpdateActions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) return

        val apkUrl = pendingApkUrl
        if (apkUrl != null) {
            pendingApkUrl = null
            downloadUpdate(apkUrl)
            return
        }

        installDownloadedUpdateWhenAllowed()
    }

    private fun requestSave(encoded: String, filename: String, mimeType: String) {
        if (pendingBase64 != null) {
            Toast.makeText(this, "A save operation is already open", Toast.LENGTH_SHORT).show()
            return
        }
        pendingBase64 = encoded
        pendingFilename = filename
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType.ifBlank { "application/octet-stream" }
            putExtra(Intent.EXTRA_TITLE, filename)
        }
        try {
            fileSaveLauncher.launch(intent)
        } catch (_: Exception) {
            pendingBase64 = null
            Toast.makeText(this, "Unable to open the Android file manager", Toast.LENGTH_LONG).show()
        }
    }

    private fun writeOutput(uri: Uri, encoded: String) {
        val filename = pendingFilename
        Thread {
            val message = try {
                val output = contentResolver.openOutputStream(uri)
                    ?: throw IllegalStateException("The selected file could not be opened")
                output.use { stream ->
                    val source = Base64InputStream(
                        ByteArrayInputStream(encoded.toByteArray(Charsets.US_ASCII)),
                        android.util.Base64.DEFAULT
                    )
                    source.use { input -> input.copyTo(stream) }
                }
                "Saved: $filename"
            } catch (error: Exception) {
                "Could not save file: ${error.message ?: "unknown error"}"
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) {
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun checkForUpdates() {
        Thread {
            val result = JSONObject()
            var connection: HttpURLConnection? = null
            try {
                connection = URL("https://api.github.com/repos/kirito-kazuto/Spritesheet-and-XML-generator-Android/releases?per_page=100")
                    .openConnection() as HttpURLConnection
                connection.requestMethod = "GET"
                connection.setRequestProperty("Accept", "application/vnd.github+json")
                connection.setRequestProperty("User-Agent", "Spritesheet-and-XML-generator-Android")
                connection.connectTimeout = 10000
                connection.readTimeout = 10000

                val status = connection.responseCode
                if (status != HttpURLConnection.HTTP_OK) {
                    throw IllegalStateException(if (status == HttpURLConnection.HTTP_NOT_FOUND) "HTTP 404" else "HTTP $status")
                }

                val releasesJson = connection.inputStream.bufferedReader().use { it.readText() }
                val releaseList = org.json.JSONArray(releasesJson)
                val releases = org.json.JSONArray()
                for (index in 0 until releaseList.length()) {
                    val release = releaseList.optJSONObject(index) ?: continue
                    if (release.optBoolean("draft", false) || release.optBoolean("prerelease", false)) continue

                    val assets = release.optJSONArray("assets")
                    var apkUrl = ""
                    if (assets != null) {
                        for (assetIndex in 0 until assets.length()) {
                            val asset = assets.optJSONObject(assetIndex) ?: continue
                            val assetName = asset.optString("name")
                            val downloadUrl = asset.optString("browser_download_url")
                            if (assetName.endsWith(".apk", ignoreCase = true) && downloadUrl.startsWith("https://github.com/")) {
                                apkUrl = downloadUrl
                                break
                            }
                        }
                    }

                    val releaseData = JSONObject()
                    releaseData.put("version", release.optString("tag_name"))
                    releaseData.put("releaseUrl", release.optString("html_url"))
                    releaseData.put("apkUrl", apkUrl)
                    releases.put(releaseData)
                }
                result.put("releases", releases)
            } catch (error: Exception) {
                result.put("error", error.message ?: "Unknown error")
            } finally {
                connection?.disconnect()
            }

            runOnUiThread {
                if (::webView.isInitialized && !isFinishing && !isDestroyed) {
                    val payload = JSONObject.quote(result.toString())
                    webView.evaluateJavascript(
                        "window.dispatchEvent(new CustomEvent('saxmlg-update-check', { detail: JSON.parse($payload) }));",
                        null
                    )
                }
            }
        }.start()
    }

    private fun openExternalUrl(url: String) {
        val uri = Uri.parse(url)
        if (uri.scheme != "https" || uri.host != "github.com") {
            Toast.makeText(this, "The update link is not valid.", Toast.LENGTH_LONG).show()
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: Exception) {
            Toast.makeText(this, "Unable to open the release page.", Toast.LENGTH_LONG).show()
        }
    }

    private fun beginUpdateInstall(url: String) {
        val uri = Uri.parse(url)
        if (uri.scheme != "https" || uri.host != "github.com") {
            Toast.makeText(this, "The APK download link is not valid.", Toast.LENGTH_LONG).show()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            pendingApkUrl = url
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).setData(Uri.parse("package:$packageName"))
                )
            } catch (_: Exception) {
                pendingApkUrl = null
                Toast.makeText(this, "Allow this app to install updates from this source.", Toast.LENGTH_LONG).show()
            }
            return
        }

        downloadUpdate(url)
    }

    private fun downloadUpdate(url: String) {
        try {
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle("Spritesheet and XML generator update")
                .setDescription("Downloading the latest version")
                .setMimeType("application/vnd.android.package-archive")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, "saxmlg-update.apk")

            val manager = getSystemService(DOWNLOAD_SERVICE) as DownloadManager
            activeUpdateDownloadId = manager.enqueue(request)
            Toast.makeText(this, "Downloading update...", Toast.LENGTH_LONG).show()
        } catch (error: Exception) {
            Toast.makeText(this, "Could not download update: ${error.message ?: "unknown error"}", Toast.LENGTH_LONG).show()
        }
    }

    private fun installDownloadedUpdateWhenAllowed() {
        val uri = pendingInstallUri ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            try {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).setData(Uri.parse("package:$packageName"))
                )
            } catch (_: Exception) {
                Toast.makeText(this, "Allow this app to install updates from this source.", Toast.LENGTH_LONG).show()
            }
            return
        }

        pendingInstallUri = null
        try {
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(installIntent)
        } catch (_: Exception) {
            Toast.makeText(this, "Unable to open the Android package installer.", Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() {
        if (downloadReceiverRegistered) {
            unregisterReceiver(updateDownloadReceiver)
            downloadReceiverRegistered = false
        }
        if (::webView.isInitialized) {
            webView.removeJavascriptInterface("SAXMLGAndroid")
            webView.destroy()
        }
        super.onDestroy()
    }

    private inner class AndroidBridge {
        @JavascriptInterface
        fun saveFile(base64: String, filename: String, mimeType: String) {
            runOnUiThread {
                requestSave(base64, filename, mimeType)
            }
        }

        @JavascriptInterface
        fun getAppVersion(): String {
            return try {
                packageManager.getPackageInfo(packageName, 0).versionName ?: "Unknown"
            } catch (_: Exception) {
                "Unknown"
            }
        }

        @JavascriptInterface
        fun checkForUpdates() {
            this@MainActivity.checkForUpdates()
        }

        @JavascriptInterface
        fun openUrl(url: String) {
            runOnUiThread { openExternalUrl(url) }
        }

        @JavascriptInterface
        fun installUpdate(url: String) {
            runOnUiThread { beginUpdateInstall(url) }
        }
    }
}
