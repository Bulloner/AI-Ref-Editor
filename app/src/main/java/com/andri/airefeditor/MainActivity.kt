package com.andri.airefeditor

import android.app.Activity
import android.content.Intent
import android.content.ClipboardManager
import android.content.ClipData
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import org.json.JSONObject

class MainActivity : AppCompatActivity() {
    private lateinit var web: WebView
    private var uploadCallback: ValueCallback<Array<Uri>>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = true
        web.settings.allowContentAccess = true
        web.webViewClient = WebViewClient()
        web.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(view: WebView?, callback: ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
                uploadCallback?.onReceiveValue(null)
                uploadCallback = callback
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                startActivityForResult(intent, 9001)
                return true
            }
        }
        web.addJavascriptInterface(AndroidBridge(), "AndroidAI")
        web.loadUrl("file:///android_asset/index.html")
        setContentView(web)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 9001) return
        val results = if (resultCode == Activity.RESULT_OK && data != null) {
            val clip = data.clipData
            if (clip != null) Array(clip.itemCount) { i -> clip.getItemAt(i).uri }
            else if (data.data != null) arrayOf(data.data!!)
            else emptyArray()
        } else emptyArray()
        uploadCallback?.onReceiveValue(results)
        uploadCallback = null
    }

    inner class AndroidBridge {
        @JavascriptInterface
        fun copyText(text: String) {
            val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("AI Ref Editor prompt", text))
            runOnUiThread { Toast.makeText(this@MainActivity, "Prompt disalin", Toast.LENGTH_SHORT).show() }
        }

        @JavascriptInterface
        fun openFlow() {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://flow.google.com/"))
                startActivity(intent)
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this@MainActivity, "Tidak bisa membuka Google Flow: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }

        @JavascriptInterface
        fun generate(apiKey: String, model: String, payload: String) {
            Thread {
                try {
                    val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/${model.trim()}:generateContent"
                    val conn = URL(endpoint).openConnection() as HttpURLConnection
                    conn.requestMethod = "POST"
                    conn.setRequestProperty("Content-Type", "application/json")
                    conn.setRequestProperty("x-goog-api-key", apiKey.trim())
                    conn.doOutput = true
                    conn.connectTimeout = 30000
                    conn.readTimeout = 120000
                    conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                    val stream: InputStream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
                    val response = stream.bufferedReader().use { it.readText() }
                    if (conn.responseCode !in 200..299) throw Exception(response)
                    val obj = JSONObject(response)
                    var imageData: String? = null
                    var mime = "image/png"
                    val candidates = obj.optJSONArray("candidates")
                    if (candidates != null && candidates.length() > 0) {
                        val parts = candidates.getJSONObject(0).optJSONObject("content")?.optJSONArray("parts")
                        if (parts != null) {
                            for (i in 0 until parts.length()) {
                                val p = parts.getJSONObject(i)
                                val inline = p.optJSONObject("inlineData") ?: p.optJSONObject("inline_data")
                                if (inline != null) {
                                    imageData = inline.optString("data", null)
                                    mime = inline.optString("mimeType", inline.optString("mime_type", "image/png"))
                                    if (!imageData.isNullOrBlank()) break
                                }
                            }
                        }
                    }
                    if (imageData.isNullOrBlank()) throw Exception("Model tidak mengembalikan gambar.")
                    val js = "window.onAiResult(${JSONObject.quote(imageData)}, ${JSONObject.quote(mime)});"
                    runOnUiThread { web.evaluateJavascript(js, null) }
                } catch (e: Exception) {
                    val msg = JSONObject.quote(e.message ?: e.toString())
                    runOnUiThread { web.evaluateJavascript("window.onAiError($msg);", null) }
                }
            }.start()
        }

        @JavascriptInterface
        fun saveImage(base64: String) {
            try {
                val bytes = Base64.getDecoder().decode(base64)
                val values = android.content.ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, "AI-Ref-Editor-${System.currentTimeMillis()}.png")
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/AI Ref Editor")
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw Exception("Gagal membuat file galeri")
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                runOnUiThread { Toast.makeText(this@MainActivity, "Hasil disimpan ke galeri", Toast.LENGTH_SHORT).show() }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this@MainActivity, "Gagal menyimpan: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }
}
