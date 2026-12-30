package com.uncertainproductions.saxmlg

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Base64InputStream
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebResourceResponse
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream

class MainActivity : ComponentActivity() {
    private lateinit var webView: WebView
    private lateinit var filePickerLauncher: ActivityResultLauncher<Intent>
    private lateinit var fileSaveLauncher: ActivityResultLauncher<Intent>
    private var pendingFileCallback: android.webkit.ValueCallback<Array<Uri>>? = null
    private var pendingBase64: String? = null
    private var pendingFilename = "output.zip"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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

    override fun onDestroy() {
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
    }
}
