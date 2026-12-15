package com.patni.investments.autosender

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class WhatsAppAutoService : AccessibilityService() {
    companion object {
        @Volatile var isSendingActive: Boolean = false
        @Volatile var lastClickTime: Long = 0L
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (!isSendingActive) return
        val pkg = event?.packageName?.toString() ?: return
        if (pkg != "com.whatsapp.w4b" && pkg != "com.whatsapp") return
        val now = System.currentTimeMillis()
        if (now - lastClickTime < 2200) return
        val root = rootInActiveWindow ?: return
        if (tryClickSend(root, pkg)) {
            lastClickTime = System.currentTimeMillis()
            isSendingActive = false
        }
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