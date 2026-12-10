package com.patni.investments

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Settings
import android.webkit.*
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var fileUploadCallback: ValueCallback<Array<Uri>>? = null
    private var pendingMediaUri: Uri? = null

    companion object {
        const val DASHBOARD_URL = "https://earnest-moxie-b36052.netlify.app"
        const val REQ_CONTACTS = 101
        const val REQ_FILE_CHOOSER = 102
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        setContentView(webView)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowContentAccess = true
        }

        webView.addJavascriptInterface(PatniAndroidBridge(), "PatniAndroidBridge")

        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean {
                fileUploadCallback?.onReceiveValue(null)
                fileUploadCallback = filePathCallback
                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(Intent.createChooser(intent, "Select File"), REQ_FILE_CHOOSER)
                return true
            }
        }

        webView.webViewClient = WebViewClient()
        webView.loadUrl(DASHBOARD_URL)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FILE_CHOOSER) {
            val uri = if (resultCode == Activity.RESULT_OK) data?.data else null
            if (uri != null) {
                pendingMediaUri = uri
                try {
                    contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                } catch (_: Exception) {}
                fileUploadCallback?.onReceiveValue(arrayOf(uri))
            } else {
                fileUploadCallback?.onReceiveValue(null)
            }
            fileUploadCallback = null
        }
    }

    inner class PatniAndroidBridge {

        @JavascriptInterface
        fun syncPhoneContacts() {
            runOnUiThread {
                if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.READ_CONTACTS)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    ActivityCompat.requestPermissions(
                        this@MainActivity,
                        arrayOf(Manifest.permission.READ_CONTACTS),
                        REQ_CONTACTS
                    )
                } else {
                    fetchAndPushContactsToWeb()
                }
            }
        }

        @JavascriptInterface
        fun startCampaign(campaignJson: String) {
            runOnUiThread {
                if (!WhatsAppAutoService.isServiceEnabled(this@MainActivity)) {
                    Toast.makeText(
                        this@MainActivity,
                        "Pehle 'Patni Investments Auto-Sender' Accessibility ON karein!",
                        Toast.LENGTH_LONG
                    ).show()
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    return@runOnUiThread
                }
                launchQueueExecution(campaignJson)
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CONTACTS && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            fetchAndPushContactsToWeb()
        }
    }

    private fun fetchAndPushContactsToWeb() {
        Thread {
            val jsonArray = JSONArray()
            val seenPhones = HashSet<String>()
            val cursor = contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null, null,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
            )
            cursor?.use {
                val nameIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (it.moveToNext()) {
                    val name = it.getString(nameIdx) ?: continue
                    val rawNum = it.getString(numIdx) ?: continue
                    val clean = rawNum.replace(Regex("\\D"), "").takeLast(10)
                    if (clean.length == 10 && !seenPhones.contains(clean)) {
                        seenPhones.add(clean)
                        val obj = JSONObject()
                        obj.put("name", name)
                        obj.put("phone", clean)
                        jsonArray.put(obj)
                    }
                }
            }
            val escaped = JSONObject.quote(jsonArray.toString())
            runOnUiThread {
                webView.evaluateJavascript("window.receiveContactsFromAndroid($escaped);", null)
            }
        }.start()
    }

    private fun launchQueueExecution(campaignJson: String) {
        val root = JSONObject(campaignJson)
        val recipients = root.getJSONArray("recipients")
        val batchSize = root.optInt("batchSize", 5)
        val minDelay = root.optInt("minDelay", 12)
        val maxDelay = root.optInt("maxDelay", 25)
        val forwardMode = root.optBoolean("forwardMediaAfterFirst", true)
        val mediaName = root.optString("mediaFileName", "")

        val queue = ArrayList<CampaignRecipient>()
        for (i in 0 until recipients.length()) {
            val item = recipients.getJSONObject(i)
            queue.add(
                CampaignRecipient(
                    name = item.getString("name"),
                    phone = item.getString("phone"),
                    message = item.getString("finalMessage")
                )
            )
        }

        if (queue.isEmpty()) return

        WhatsAppAutoService.startQueue(
            context = this,
            list = queue,
            mediaUri = if (mediaName.isNotEmpty()) pendingMediaUri else null,
            forwardAfterFirst = forwardMode,
            batchSize = batchSize,
            minDelaySec = minDelay,
            maxDelaySec = maxDelay
        )
    }
}
