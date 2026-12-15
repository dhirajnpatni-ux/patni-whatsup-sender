package com.patni.investments.autosender

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class WhatsAppAutoService : AccessibilityService() {

    companion object {
        @Volatile var isSendingActive: Boolean = false
        @Volatile var lastClickTime: Long = 0L
        @Volatile var messageSentConfirmed: Boolean = false
        @Volatile var lastNumberInvalid: Boolean = false
        @Volatile var targetPkg: String = "com.whatsapp.w4b"
    }

    private val handler = Handler(Looper.getMainLooper())

    private val periodicScanner = object : Runnable {
        override fun run() {
            if (isSendingActive) {
                scanAndAct()
                handler.postDelayed(this, 1000L)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isSendingActive) return
        val pkg = event?.packageName?.toString() ?: return
        if (pkg != "com.whatsapp.w4b" && pkg != "com.whatsapp") return
        targetPkg = pkg
        scanAndAct()
        handler.removeCallbacks(periodicScanner)
        handler.postDelayed(periodicScanner, 1000L)
    }

    private fun scanAndAct() {
        if (!isSendingActive) return
        val now = System.currentTimeMillis()
        if (now - lastClickTime < 1500) return

        val root = rootInActiveWindow ?: return

        if (detectAndDismissInvalidNumber(root)) {
            lastClickTime = System.currentTimeMillis()
            isSendingActive = false
            lastNumberInvalid = true
            returnToApp(900L)
            return
        }

        if (tryClickSend(root, targetPkg)) {
            lastClickTime = System.currentTimeMillis()
            isSendingActive = false
            messageSentConfirmed = true
            returnToApp(1600L)
        }
    }

    private fun detectAndDismissInvalidNumber(root: AccessibilityNodeInfo): Boolean {
        val errorPhrases = listOf(
            "isn't on WhatsApp",
            "not on WhatsApp",
            "shared via url is invalid",
            "WhatsApp पर नहीं है",
            "अमान्य है"
        )
        var foundError = false
        for (phrase in errorPhrases) {
            val matches = root.findAccessibilityNodeInfosByText(phrase)
            if (!matches.isNullOrEmpty()) {
                foundError = true
                break
            }
        }
        if (!foundError) return false

        for (lbl in listOf("OK", "ठीक है")) {
            val okNodes = root.findAccessibilityNodeInfosByText(lbl)
            for (node in okNodes) {
                if (node.isVisibleToUser) clickNodeOrParent(node)
            }
        }
        return true
    }

    private fun tryClickSend(root: AccessibilityNodeInfo, pkg: String): Boolean {
        val ids = listOf(
            "$pkg:id/send",
            "$pkg:id/media_send",
            "$pkg:id/send_media_btn",
            "$pkg:id/caption_send"
        )
        for (id in ids) {
            val nodes = root.findAccessibilityNodeInfosByViewId(id)
            for (node in nodes) {
                if (node.isVisibleToUser && clickNodeOrParent(node)) return true
            }
        }

        val descList = listOf("Send", "भेजें")
        for (desc in descList) {
            val nodes = root.findAccessibilityNodeInfosByText(desc)
            for (node in nodes) {
                val cd = node.contentDescription?.toString() ?: ""
                if (cd.equals(desc, ignoreCase = true) && node.isVisibleToUser) {
                    if (clickNodeOrParent(node)) return true
                }
            }
        }

        val dm = resources.displayMetrics
        val minX = (dm.widthPixels * 0.70).toInt()
        val minY = (dm.heightPixels * 0.75).toInt()
        val candidate = findBottomRightButton(root, minX, minY)
        if (candidate != null) {
            if (candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            val rect = Rect()
            candidate.getBoundsInScreen(rect)
            if (!rect.isEmpty) {
                tapScreen(rect.centerX().toFloat(), rect.centerY().toFloat())
                return true
            }
        }
        return false
    }

    private fun findBottomRightButton(node: AccessibilityNodeInfo?, minX: Int, minY: Int): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser && node.isClickable) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val cls = node.className?.toString() ?: ""
            if (rect.left >= minX && rect.top >= minY && (cls.contains("ImageButton") || cls.contains("Button") || cls.contains("ImageView"))) {
                return node
            }
        }
        for (i in 0 until node.childCount) {
            val found = findBottomRightButton(node.getChild(i), minX, minY)
            if (found != null) return found
        }
        return null
    }

    private fun tapScreen(x: Float, y: Float) {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 60)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    private fun returnToApp(delayMs: Long) {
        // Step 1: First System Back to exit WhatsApp chat/preview
        handler.postDelayed({
            performGlobalAction(GLOBAL_ACTION_BACK)
        }, delayMs)

        // Step 2: Second System Back if still inside WhatsApp Business home screen
        handler.postDelayed({
            val currentPkg = rootInActiveWindow?.packageName?.toString() ?: ""
            if (currentPkg == "com.whatsapp.w4b" || currentPkg == "com.whatsapp") {
                performGlobalAction(GLOBAL_ACTION_BACK)
            }
        }, delayMs + 750L)

        // Step 3: Fallback direct bring-to-front if still not on Patni Bulk Sender
        handler.postDelayed({
            val currentPkg = rootInActiveWindow?.packageName?.toString() ?: ""
            if (currentPkg != packageName) {
                try {
                    val backIntent = Intent(applicationContext, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    }
                    startActivity(backIntent)
                } catch (_: Exception) { }
            }
        }, delayMs + 1400L)
    }

    private fun clickNodeOrParent(node: AccessibilityNodeInfo?): Boolean {
        var curr = node
        while (curr != null) {
            if (curr.isClickable) return curr.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            curr = curr.parent
        }
        return false
    }

    override fun onInterrupt() {}
}