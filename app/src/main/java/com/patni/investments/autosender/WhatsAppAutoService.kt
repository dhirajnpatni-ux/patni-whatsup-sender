package com.patni.investments.autosender

import android.accessibilityservice.AccessibilityService
import android.content.Intent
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
    }

    private val handler = Handler(Looper.getMainLooper())

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isSendingActive) return
        val pkg = event?.packageName?.toString() ?: return
        if (pkg != "com.whatsapp.w4b" && pkg != "com.whatsapp") return

        val now = System.currentTimeMillis()
        if (now - lastClickTime < 1800) return

        val root = rootInActiveWindow ?: return

        // 1. Check if number is NOT on WhatsApp
        if (detectAndDismissInvalidNumber(root)) {
            lastClickTime = System.currentTimeMillis()
            isSendingActive = false
            lastNumberInvalid = true
            returnToApp(900L)
            return
        }

        // 2. Otherwise click Send button
        if (tryClickSend(root, pkg)) {
            lastClickTime = System.currentTimeMillis()
            isSendingActive = false
            messageSentConfirmed = true
            returnToApp(1800L)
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

        val okLabels = listOf("OK", "ठीक है")
        for (lbl in okLabels) {
            val okNodes = root.findAccessibilityNodeInfosByText(lbl)
            for (node in okNodes) {
                if (node.isVisibleToUser) {
                    clickNodeOrParent(node)
                }
            }
        }
        return true
    }

    private fun returnToApp(delayMs: Long) {
        handler.postDelayed({
            try {
                val backIntent = Intent(applicationContext, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                }
                startActivity(backIntent)
            } catch (_: Exception) {
                performGlobalAction(GLOBAL_ACTION_BACK)
            }
        }, delayMs)
    }

    private fun tryClickSend(root: AccessibilityNodeInfo, pkg: String): Boolean {
        val ids = listOf("$pkg:id/send", "$pkg:id/media_send")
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
        return false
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