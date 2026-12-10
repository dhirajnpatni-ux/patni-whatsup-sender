package com.patni.investments

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.net.URLEncoder
import kotlin.random.Random

data class CampaignRecipient(
    val name: String,
    val phone: String,
    val message: String
)

class WhatsAppAutoService : AccessibilityService() {

    companion object {
        var isRunning = false
        private var recipients: List<CampaignRecipient> = emptyList()
        private var currentIndex = 0
        private var mediaUri: Uri? = null
        private var forwardAfterFirst = true
        private var batchSize = 5
        private var minDelaySec = 12
        private var maxDelaySec = 25
        private var stage = "IDLE"

        fun isServiceEnabled(context: Context): Boolean {
            val expected = "${context.packageName}/${WhatsAppAutoService::class.java.canonicalName}"
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabled)
            while (splitter.hasNext()) {
                if (splitter.next().equals(expected, ignoreCase = true)) return true
            }
            return false
        }

        fun startQueue(
            context: Context,
            list: List<CampaignRecipient>,
            mediaUri: Uri?,
            forwardAfterFirst: Boolean,
            batchSize: Int,
            minDelaySec: Int,
            maxDelaySec: Int
        ) {
            this.recipients = list
            this.currentIndex = 0
            this.mediaUri = mediaUri
            this.forwardAfterFirst = forwardAfterFirst
            this.batchSize = batchSize
            this.minDelaySec = minDelaySec
            this.maxDelaySec = maxDelaySec
            this.isRunning = true

            dispatchCurrentCustomer(context)
        }

        private fun dispatchCurrentCustomer(context: Context) {
            if (!isRunning || currentIndex >= recipients.size) {
                isRunning = false
                stage = "IDLE"
                return
            }

            val person = recipients[currentIndex]
            val cleanPhone = "91" + person.phone.replace(Regex("\\D"), "").takeLast(10)

            if (currentIndex == 0 && mediaUri != null) {
                stage = "SEND_FIRST_MEDIA"
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = context.contentResolver.getType(mediaUri!!) ?: "*/*"
                    putExtra(Intent.EXTRA_STREAM, mediaUri)
                    putExtra(Intent.EXTRA_TEXT, person.message)
                    putExtra("jid", "$cleanPhone@s.whatsapp.net")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                openWhatsAppIntent(context, intent)
            } else {
                stage = "SEND_TEXT"
                val encoded = URLEncoder.encode(person.message, "UTF-8")
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$cleanPhone&text=$encoded")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                openWhatsAppIntent(context, intent)
            }
        }

        private fun openWhatsAppIntent(context: Context, baseIntent: Intent) {
            val pm = context.packageManager
            val w4b = pm.getLaunchIntentForPackage("com.whatsapp.w4b")
            baseIntent.setPackage(if (w4b != null) "com.whatsapp.w4b" else "com.whatsapp")
            context.startActivity(baseIntent)
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastActionTime = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isRunning || currentIndex >= recipients.size) return
        val now = System.currentTimeMillis()
        if (now - lastActionTime < 1400) return

        val root = rootInActiveWindow ?: return

        when (stage) {
            "SEND_FIRST_MEDIA", "SEND_TEXT" -> {
                val sendBtn = findNodeByDescriptionOrId(root, listOf("Send", "send"))
                if (sendBtn != null && sendBtn.isClickable) {
                    lastActionTime = now
                    sendBtn.performAction(AccessibilityNodeInfo.ACTION_CLICK)

                    if (stage == "SEND_TEXT" && mediaUri != null && forwardAfterFirst && currentIndex > 0) {
                        stage = "OPEN_FIRST_CHAT_FOR_FORWARD"
                        handler.postDelayed({
                            val firstPhone = "91" + recipients[0].phone.replace(Regex("\\D"), "").takeLast(10)
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$firstPhone")).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            openWhatsAppIntent(this, intent)
                        }, 1800)
                    } else {
                        scheduleNextCustomer()
                    }
                }
            }

            "OPEN_FIRST_CHAT_FOR_FORWARD" -> {
                val fwdIcon = findNodeByDescriptionOrId(root, listOf("Forward", "forward"))
                if (fwdIcon != null && fwdIcon.isClickable) {
                    lastActionTime = now
                    stage = "SELECT_FORWARD_TARGET"
                    fwdIcon.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                }
            }

            "SELECT_FORWARD_TARGET" -> {
                val targetName = recipients[currentIndex].name
                val targetNode = findNodeByText(root, targetName)
                if (targetNode != null) {
                    lastActionTime = now
                    clickParentClickable(targetNode)
                    handler.postDelayed({
                        val freshRoot = rootInActiveWindow
                        val sendFwd = freshRoot?.let { findNodeByDescriptionOrId(it, listOf("Send", "send")) }
                        sendFwd?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        scheduleNextCustomer()
                    }, 1200)
                }
            }
        }
    }

    private fun scheduleNextCustomer() {
        currentIndex++
        if (currentIndex >= recipients.size) {
            isRunning = false
            stage = "IDLE"
            return
        }

        val delayMs = if (currentIndex % batchSize == 0) {
            Random.nextInt(minDelaySec, maxDelaySec + 1) * 1000L
        } else {
            Random.nextLong(2500L, 4500L)
        }

        handler.postDelayed({
            dispatchCurrentCustomer(this)
        }, delayMs)
    }

    private fun findNodeByDescriptionOrId(root: AccessibilityNodeInfo, keywords: List<String>): AccessibilityNodeInfo? {
        for (kw in keywords) {
            val list = root.findAccessibilityNodeInfosByText(kw)
            for (node in list) {
                val desc = node.contentDescription?.toString() ?: ""
                if (desc.equals(kw, ignoreCase = true) && node.isClickable) return node
                var parent = node.parent
                while (parent != null) {
                    if (parent.isClickable && desc.contains(kw, ignoreCase = true)) return parent
                    parent = parent.parent
                }
            }
        }
        return null
    }

    private fun findNodeByText(root: AccessibilityNodeInfo, text: String): AccessibilityNodeInfo? {
        val list = root.findAccessibilityNodeInfosByText(text)
        return list.firstOrNull()
    }

    private fun clickParentClickable(node: AccessibilityNodeInfo) {
        var curr: AccessibilityNodeInfo? = node
        while (curr != null) {
            if (curr.isClickable) {
                curr.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                return
            }
            curr = curr.parent
        }
    }

    override fun onInterrupt() {
        isRunning = false
    }
}
