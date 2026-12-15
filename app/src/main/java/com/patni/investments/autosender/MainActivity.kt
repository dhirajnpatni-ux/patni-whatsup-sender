package com.patni.investments.autosender

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

data class CustomerItem(
    val id: String,
    val name: String,
    val phone: String,
    val groups: MutableList<String> = mutableListOf(),
    var selected: Boolean = false
)

class MainActivity : AppCompatActivity() {

    private val allCustomers = mutableListOf<CustomerItem>()
    private val filteredCustomers = mutableListOf<CustomerItem>()
    private val removedNonWaList = mutableListOf<CustomerItem>()
    private val groupList = mutableListOf("No Group", "All", "Mutual Fund", "Insurance", "VIP")
    private var currentGroup = "No Group"
    private var searchQuery = ""
    private var targetPackage = "com.whatsapp.w4b"

    private var stagedMediaFile: File? = null
    private var stagedMimeType: String = "*/*"

    private lateinit var groupChipsContainer: LinearLayout
    private lateinit var searchInput: EditText
    private lateinit var selectAllCheck: CheckBox
    private lateinit var countLabel: TextView
    private lateinit var listView: ListView
    private lateinit var messageInput: EditText
    private lateinit var mediaLabel: TextView
    private lateinit var clearMediaBtn: TextView
    private lateinit var delayInput: EditText
    private lateinit var statusLabel: TextView
    private lateinit var startBtn: Button
    private lateinit var stopBtn: Button
    private lateinit var adapter: CustomerAdapter

    private val handler = Handler(Looper.getMainLooper())
    private var sendingQueue = mutableListOf<CustomerItem>()
    private var currentIndex = 0
    private var activeCustomer: CustomerItem? = null
    private var isRunning = false
    private var waitingForReturn = false

    private val mediaPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) copyUriToCache(uri)
    }

    private val restorePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) restoreBackupFromUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        loadSavedData()
        buildUI()
        renderGroupChips()
        refreshList()
    }

    override fun onResume() {
        super.onResume()
        if (isRunning && waitingForReturn) {
            waitingForReturn = false
            handler.removeCallbacksAndMessages(null)

            val finishedCust = activeCustomer
            activeCustomer = null

            if (WhatsAppAutoService.lastNumberInvalid && finishedCust != null) {
                WhatsAppAutoService.lastNumberInvalid = false
                allCustomers.removeAll { it.phone == finishedCust.phone }
                if (removedNonWaList.none { it.phone == finishedCust.phone }) {
                    removedNonWaList.add(finishedCust)
                }
                saveData()
                renderGroupChips()
                refreshList()
                statusLabel.text = "Removed Non-WA: ${finishedCust.name}. Next in 2s..."
                handler.postDelayed({ processNextCustomer() }, 2000L)
            } else if (WhatsAppAutoService.messageSentConfirmed) {
                WhatsAppAutoService.messageSentConfirmed = false
                val gapSec = (delayInput.text.toString().toLongOrNull() ?: 5L).coerceAtLeast(3L)
                statusLabel.text = "Sent [${currentIndex}/${sendingQueue.size}]. Next in ${gapSec}s..."
                handler.postDelayed({ processNextCustomer() }, gapSec * 1000L)
            } else {
                isRunning = false
                WhatsAppAutoService.isSendingActive = false
                statusLabel.text = "Paused (Send not confirmed). Tap START to resume."
            }
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun makePill(bgHex: String, strokeHex: String? = null, radiusDp: Int = 18): GradientDrawable {
        return GradientDrawable().apply {
            setColor(Color.parseColor(bgHex))
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeHex != null) {
                setStroke(dp(1), Color.parseColor(strokeHex))
            }
        }
    }

    private fun buildUI() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F4F6F9"))
        }

        // 1. Royal Blue & Gold Header with Menu Button
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#0D2B52"))
            setPadding(dp(16), dp(12), dp(12), dp(12))
        }
        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(this).apply {
            text = "PATNI INVESTMENTS - WASHIM"
            setTextColor(Color.parseColor("#D4AF37"))
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
        }
        val subTv = TextView(this).apply {
            text = "WhatsApp Business Sender | 9175303000"
            setTextColor(Color.WHITE)
            textSize = 11f
        }
        titleBox.addView(titleTv)
        titleBox.addView(subTv)

        val menuBtn = TextView(this).apply {
            text = "⋮"
            setTextColor(Color.parseColor("#D4AF37"))
            textSize = 24f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(14), dp(4), dp(14), dp(4))
            setOnClickListener { showMainMenu(this) }
        }
        header.addView(titleBox)
        header.addView(menuBtn)
        root.addView(header)

        // Gold Accent Line
        val goldLine = View(this).apply {
            setBackgroundColor(Color.parseColor("#D4AF37"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3))
        }
        root.addView(goldLine)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(dp(12), dp(8), dp(12), dp(10))
        }

        // 2. Horizontal Group Chips Bar
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(2), 0, dp(6))
        }
        groupChipsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        chipScroll.addView(groupChipsContainer)
        body.addView(chipScroll)

        // 3. Search + Select All + Assign Groups Row
        val searchBox = EditText(this).apply {
            hint = "Search customer name or mobile..."
            textSize = 13f
            background = makePill("#FFFFFF", "#CBD5E1", 10)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    searchQuery = s?.toString()?.trim()?.lowercase() ?: ""
                    refreshList()
                }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            })
        }
        searchInput = searchBox
        body.addView(searchBox)

        val actionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        selectAllCheck = CheckBox(this).apply {
            text = "All"
            textSize = 12f
            setOnClickListener {
                val checked = isChecked
                filteredCustomers.forEach { it.selected = checked }
                adapter.notifyDataSetChanged()
                updateCountLabel()
                saveData()
            }
        }
        countLabel = TextView(this).apply {
            text = "Sel: 0 | View: 0"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#0D2B52"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(8), 0, dp(6), 0)
        }
        val assignBtn = TextView(this).apply {
            text = "Assign Groups ▾"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#0D2B52"))
            background = makePill("#FFFFFF", "#0D2B52", 8)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { showAssignMultipleGroupsDialog() }
        }
        actionBar.addView(selectAllCheck)
        actionBar.addView(countLabel)
        actionBar.addView(assignBtn)
        body.addView(actionBar)

        // 4. Customer Contact List
        adapter = CustomerAdapter()
        listView = ListView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setBackgroundColor(Color.parseColor("#F4F6F9"))
            divider = null
            dividerHeight = dp(6)
            adapter = this@MainActivity.adapter
        }
        body.addView(listView)

        // 5. Large Comfortable Message Typing Box
        messageInput = EditText(this).apply {
            hint = "यहाँ अपना मैसेज लिखें ({name} लिखने पर कस्टमर का नाम अपने आप आएगा)..."
            minLines = 4
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
            textSize = 14f
            setTextColor(Color.BLACK)
            background = makePill("#FFFFFF", "#0D2B52", 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }
        body.addView(messageInput)

        // 6. Compact Single-Line Attachment & Delay Row
        val attachRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(6))
        }
        val attachBtn = TextView(this).apply {
            text = "📎 Attach"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = makePill("#1B4F72", null, 8)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            setOnClickListener { mediaPicker.launch(arrayOf("video/*", "image/*", "application/pdf")) }
        }
        mediaLabel = TextView(this).apply {
            text = "No file attached"
            textSize = 12f
            setTextColor(Color.DKGRAY)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setPadding(dp(8), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        clearMediaBtn = TextView(this).apply {
            text = "✕"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#C0392B"))
            visibility = View.GONE
            setPadding(dp(6), dp(4), dp(8), dp(4))
            setOnClickListener {
                stagedMediaFile = null
                mediaLabel.text = "No file attached"
                visibility = View.GONE
            }
        }
        val gapLbl = TextView(this).apply {
            text = "Gap:"
            textSize = 12f
            setTextColor(Color.BLACK)
        }
        delayInput = EditText(this).apply {
            setText("5")
            textSize = 12f
            gravity = Gravity.CENTER
            background = makePill("#FFFFFF", "#CBD5E1", 6)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            layoutParams = LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = dp(4)
                rightMargin = dp(4)
            }
        }
        val secLbl = TextView(this).apply {
            text = "s"
            textSize = 12f
        }
        attachRow.addView(attachBtn)
        attachRow.addView(mediaLabel)
        attachRow.addView(clearMediaBtn)
        attachRow.addView(gapLbl)
        attachRow.addView(delayInput)
        attachRow.addView(secLbl)
        body.addView(attachRow)

        // 7. Status & Start/Stop Buttons
        statusLabel = TextView(this).apply {
            text = "Ready (${if (targetPackage == "com.whatsapp.w4b") "WA Business" else "Normal WA"})"
            setTextColor(Color.parseColor("#0D2B52"))
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(6))
        }
        body.addView(statusLabel)

        val bottomRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        startBtn = Button(this).apply {
            text = "START SENDING"
            setBackgroundColor(Color.parseColor("#1E8449"))
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f).apply { rightMargin = dp(8) }
            setOnClickListener { startBulkSending() }
        }
        stopBtn = Button(this).apply {
            text = "STOP"
            setBackgroundColor(Color.parseColor("#C0392B"))
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { stopBulkSending() }
        }
        bottomRow.addView(startBtn)
        bottomRow.addView(stopBtn)
        body.addView(bottomRow)

        root.addView(body)
        setContentView(root)
    }

    private fun showMainMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        val waModeTitle = if (targetPackage == "com.whatsapp.w4b") "Switch to Normal WhatsApp" else "Switch to WhatsApp Business"
        popup.menu.add(0, 1, 0, "Sync Phone Contacts")
        popup.menu.add(0, 2, 1, "Enable Auto-Send (Accessibility)")
        popup.menu.add(0, 3, 2, waModeTitle)
        popup.menu.add(0, 4, 3, "Create New Group (+)")
        popup.menu.add(0, 5, 4, "Save / Update Backup on Google Drive")
        popup.menu.add(0, 6, 5, "Restore Backup from File")
        popup.menu.add(0, 7, 6, "Removed Non-WhatsApp Numbers (${removedNonWaList.size})")

        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> checkAndSyncContacts()
                2 -> {
                    Toast.makeText(this, "Enable 'Patni Bulk Auto-Sender'", Toast.LENGTH_LONG).show()
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }
                3 -> {
                    targetPackage = if (targetPackage == "com.whatsapp.w4b") "com.whatsapp" else "com.whatsapp.w4b"
                    val label = if (targetPackage == "com.whatsapp.w4b") "WA Business" else "Normal WA"
                    statusLabel.text = "Ready ($label)"
                    Toast.makeText(this, "Switched to $label", Toast.LENGTH_SHORT).show()
                }
                4 -> showCreateGroupDialog()
                5 -> shareBackupToGoogleDrive()
                6 -> restorePicker.launch(arrayOf("application/json", "*/*"))
                7 -> showRemovedNonWaDialog()
            }
            true
        }
        popup.show()
    }

    private fun renderGroupChips() {
        groupChipsContainer.removeAllViews()
        for (grp in groupList) {
            val isSelected = grp.equals(currentGroup, ignoreCase = true)
            val count = when (grp) {
                "All" -> allCustomers.size
                "No Group" -> allCustomers.count { it.groups.isEmpty() }
                else -> allCustomers.count { it.groups.any { g -> g.equals(grp, ignoreCase = true) } }
            }

            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = if (isSelected) makePill("#0D2B52", "#0D2B52", 18) else makePill("#FFFFFF", "#D4AF37", 18)
                setPadding(dp(12), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = dp(6)
                }
            }

            val lbl = TextView(this).apply {
                text = "$grp ($count)"
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (isSelected) Color.WHITE else Color.parseColor("#0D2B52"))
                setOnClickListener {
                    currentGroup = grp
                    renderGroupChips()
                    refreshList()
                }
            }
            chip.addView(lbl)

            if (grp != "No Group" && grp != "All") {
                val delX = TextView(this).apply {
                    text = "  ✕"
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (isSelected) Color.parseColor("#D4AF37") else Color.parseColor("#C0392B"))
                    setOnClickListener { confirmDeleteGroup(grp) }
                }
                chip.addView(delX)
            }
            groupChipsContainer.addView(chip)
        }

        // Quick + New Group Chip
        val addChip = TextView(this).apply {
            text = "+ New Group"
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1E8449"))
            background = makePill("#FFFFFF", "#1E8449", 18)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { showCreateGroupDialog() }
        }
        groupChipsContainer.addView(addChip)
    }

    private fun confirmDeleteGroup(groupToDelete: String) {
        AlertDialog.Builder(this)
            .setTitle("ग्रुप डिलीट करें?")
            .setMessage("क्या आप '$groupToDelete' ग्रुप को डिलीट करना चाहते हैं? इस ग्रुप के कॉन्टैक्ट्स सुरक्षित रहेंगे।")
            .setPositiveButton("हाँ, डिलीट करें") { _, _ ->
                allCustomers.forEach { c ->
                    c.groups.removeAll { it.equals(groupToDelete, ignoreCase = true) }
                }
                groupList.remove(groupToDelete)
                if (currentGroup.equals(groupToDelete, ignoreCase = true)) {
                    currentGroup = "No Group"
                }
                saveData()
                renderGroupChips()
                refreshList()
                Toast.makeText(this, "'$groupToDelete' deleted", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("नहीं (Cancel)", null)
            .show()
    }

    private fun showCreateGroupDialog() {
        val input = EditText(this).apply { hint = "नये ग्रुप का नाम (जैसे: SIP Clients)" }
        AlertDialog.Builder(this)
            .setTitle("नया ग्रुप बनाएं")
            .setView(input)
            .setPositiveButton("Create") { _, _ ->
                val g = input.text.toString().trim()
                if (g.isNotEmpty() && groupList.none { it.equals(g, ignoreCase = true) }) {
                    groupList.add(g)
                    currentGroup = g
                    saveData()
                    renderGroupChips()
                    refreshList()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAssignMultipleGroupsDialog() {
        val selected = allCustomers.filter { it.selected }
        if (selected.isEmpty()) {
            Toast.makeText(this, "पहले कम से कम एक कॉन्टैक्ट चुनें!", Toast.LENGTH_SHORT).show()
            return
        }
        val assignableGroups = groupList.filter { it != "No Group" && it != "All" }.toTypedArray()
        if (assignableGroups.isEmpty()) {
            Toast.makeText(this, "पहले नया ग्रुप बनाएं!", Toast.LENGTH_SHORT).show()
            return
        }
        val checkedItems = BooleanArray(assignableGroups.size) { idx ->
            val g = assignableGroups[idx]
            selected.all { c -> c.groups.any { it.equals(g, ignoreCase = true) } }
        }

        AlertDialog.Builder(this)
            .setTitle("${selected.size} Contacts के ग्रुप्स चुनें")
            .setMultiChoiceItems(assignableGroups, checkedItems) { _, which, isChecked ->
                checkedItems[which] = isChecked
            }
            .setPositiveButton("Save Groups") { _, _ ->
                for (i in assignableGroups.indices) {
                    val grpName = assignableGroups[i]
                    if (checkedItems[i]) {
                        selected.forEach { c ->
                            if (c.groups.none { it.equals(grpName, ignoreCase = true) }) {
                                c.groups.add(grpName)
                            }
                        }
                    } else {
                        selected.forEach { c ->
                            c.groups.removeAll { it.equals(grpName, ignoreCase = true) }
                        }
                    }
                }
                saveData()
                renderGroupChips()
                refreshList()
                Toast.makeText(this, "Groups updated & auto-backed up!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRemovedNonWaDialog() {
        if (removedNonWaList.isEmpty()) {
            Toast.makeText(this, "अभी कोई Non-WhatsApp नंबर नहीं हटाया गया है।", Toast.LENGTH_SHORT).show()
            return
        }
        val names = removedNonWaList.map { "${it.name} (+${it.phone})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Removed Non-WhatsApp Numbers (${names.size})")
            .setItems(names, null)
            .setPositiveButton("Restore All") { _, _ ->
                allCustomers.addAll(removedNonWaList)
                removedNonWaList.clear()
                saveData()
                renderGroupChips()
                refreshList()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun copyUriToCache(uri: Uri) {
        try {
            val mime = contentResolver.getType(uri) ?: "*/*"
            var fileName = "patni_attachment"
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && nameIdx >= 0) fileName = cursor.getString(nameIdx)
            }
            val destFile = File(cacheDir, fileName)
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(destFile).use { output -> input.copyTo(output) }
            }
            stagedMediaFile = destFile
            stagedMimeType = mime
            mediaLabel.text = fileName
            clearMediaBtn.visibility = View.VISIBLE
            Toast.makeText(this, "Attached: $fileName", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "File error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun checkAndSyncContacts() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.READ_CONTACTS), 101)
            return
        }
        syncContactsFromPhone()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 101 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            syncContactsFromPhone()
        }
    }

    private fun syncContactsFromPhone() {
        val existingMap = allCustomers.associateBy { it.phone }
        val removedPhones = removedNonWaList.map { it.phone }.toSet()
        val seen = mutableSetOf<String>()
        val freshList = mutableListOf<CustomerItem>()

        val cursor = contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER),
            null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
        )
        cursor?.use {
            val nameIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (it.moveToNext()) {
                val name = it.getString(nameIdx)?.trim() ?: continue
                val rawNum = it.getString(numIdx) ?: continue
                val clean = normalizeIndianPhone(rawNum)
                if (clean.length >= 10 && !seen.contains(clean) && !removedPhones.contains(clean)) {
                    seen.add(clean)
                    val old = existingMap[clean]
                    val validGroups = old?.groups?.filter { g -> groupList.contains(g) }?.toMutableList() ?: mutableListOf()
                    freshList.add(CustomerItem(clean, name, clean, validGroups, old?.selected ?: false))
                }
            }
        }
        allCustomers.clear()
        allCustomers.addAll(freshList)
        saveData()
        renderGroupChips()
        refreshList()
        Toast.makeText(this, "Synced ${allCustomers.size} contacts!", Toast.LENGTH_SHORT).show()
    }

    private fun normalizeIndianPhone(raw: String): String {
        val digits = raw.replace(Regex("\\D"), "")
        return when {
            digits.length == 10 -> "91$digits"
            digits.length == 11 && digits.startsWith("0") -> "91${digits.substring(1)}"
            digits.length == 12 && digits.startsWith("91") -> digits
            else -> digits
        }
    }

    private fun refreshList() {
        filteredCustomers.clear()
        for (c in allCustomers) {
            val groupMatch = when (currentGroup) {
                "All" -> true
                "No Group" -> c.groups.isEmpty()
                else -> c.groups.any { it.equals(currentGroup, ignoreCase = true) }
            }
            val searchMatch = searchQuery.isEmpty() || c.name.lowercase().contains(searchQuery) || c.phone.contains(searchQuery)
            if (groupMatch && searchMatch) filteredCustomers.add(c)
        }
        selectAllCheck.isChecked = filteredCustomers.isNotEmpty() && filteredCustomers.all { it.selected }
        adapter.notifyDataSetChanged()
        updateCountLabel()
    }

    private fun updateCountLabel() {
        val selTotal = allCustomers.count { it.selected }
        countLabel.text = "Sel: $selTotal | View: ${filteredCustomers.size}"
    }

    private fun startBulkSending() {
        val selected = allCustomers.filter { it.selected }
        if (selected.isEmpty()) {
            Toast.makeText(this, "कोई कॉन्टैक्ट सेलेक्ट नहीं है!", Toast.LENGTH_SHORT).show()
            return
        }
        val rawMsg = messageInput.text.toString().trim()
        if (rawMsg.isEmpty() && stagedMediaFile == null) {
            Toast.makeText(this, "मैसेज लिखें या वीडियो/फ़ोटो अटैच करें!", Toast.LENGTH_SHORT).show()
            return
        }
        sendingQueue = selected.toMutableList()
        currentIndex = 0
        isRunning = true
        waitingForReturn = false
        processNextCustomer()
    }

    private fun stopBulkSending() {
        isRunning = false
        waitingForReturn = false
        WhatsAppAutoService.isSendingActive = false
        handler.removeCallbacksAndMessages(null)
        statusLabel.text = "Stopped by user."
    }

    private fun processNextCustomer() {
        if (!isRunning || currentIndex >= sendingQueue.size) {
            isRunning = false
            waitingForReturn = false
            WhatsAppAutoService.isSendingActive = false
            statusLabel.text = "Completed! Processed ${sendingQueue.size} customers."
            Toast.makeText(this, "All messages processed!", Toast.LENGTH_LONG).show()
            return
        }

        val cust = sendingQueue[currentIndex]
        activeCustomer = cust
        val personalMsg = messageInput.text.toString().trim().replace("{name}", cust.name, ignoreCase = true)
        statusLabel.text = "Sending [${currentIndex + 1}/${sendingQueue.size}]: ${cust.name}"

        currentIndex++
        waitingForReturn = true
        WhatsAppAutoService.messageSentConfirmed = false
        WhatsAppAutoService.lastNumberInvalid = false
        WhatsAppAutoService.isSendingActive = true

        try {
            val file = stagedMediaFile
            if (file != null && file.exists()) {
                val contentUri = FileProvider.getUriForFile(this, "${applicationContext.packageName}.fileprovider", file)
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = stagedMimeType
                    setPackage(targetPackage)
                    putExtra(Intent.EXTRA_STREAM, contentUri)
                    if (personalMsg.isNotEmpty()) putExtra(Intent.EXTRA_TEXT, personalMsg)
                    putExtra("jid", "${cust.phone}@s.whatsapp.net")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(sendIntent)
            } else {
                val encoded = Uri.encode(personalMsg)
                val url = "https://api.whatsapp.com/send?phone=${cust.phone}&text=$encoded"
                val textIntent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    setPackage(targetPackage)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(textIntent)
            }
        } catch (e: Exception) {
            waitingForReturn = false
            Toast.makeText(this, "Error: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun buildBackupJsonString(): String {
        val rootObj = JSONObject()
        rootObj.put("groups", JSONArray(groupList))

        val custArr = JSONArray()
        for (c in allCustomers) {
            val obj = JSONObject()
            obj.put("id", c.id)
            obj.put("name", c.name)
            obj.put("phone", c.phone)
            obj.put("groups", JSONArray(c.groups))
            obj.put("selected", c.selected)
            custArr.put(obj)
        }
        rootObj.put("customers", custArr)

        val remArr = JSONArray()
        for (r in removedNonWaList) {
            val obj = JSONObject()
            obj.put("id", r.id)
            obj.put("name", r.name)
            obj.put("phone", r.phone)
            remArr.put(obj)
        }
        rootObj.put("removedNonWa", remArr)
        return rootObj.toString(2)
    }

    private fun saveData() {
        val jsonStr = buildBackupJsonString()
        val prefs = getSharedPreferences("PatniSenderPrefs", Context.MODE_PRIVATE)
        prefs.edit().putString("full_backup_json", jsonStr).apply()

        // Auto-update local backup file continuously for Android Google Drive Cloud Backup
        try {
            val backupFile = File(filesDir, "Patni_Groups_Backup.json")
            backupFile.writeText(jsonStr)
        } catch (_: Exception) { }
    }

    private fun shareBackupToGoogleDrive() {
        try {
            val jsonStr = buildBackupJsonString()
            val outFile = File(cacheDir, "Patni_Groups_Backup.json")
            outFile.writeText(jsonStr)
            val uri = FileProvider.getUriForFile(this, "${applicationContext.packageName}.fileprovider", outFile)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "application/json"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Patni_Groups_Backup.json")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, "Google Drive चुनें (Save to Drive)"))
        } catch (e: Exception) {
            Toast.makeText(this, "Backup error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun restoreBackupFromUri(uri: Uri) {
        try {
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return
            parseBackupJson(text)
            saveData()
            renderGroupChips()
            refreshList()
            Toast.makeText(this, "Backup Restored (${allCustomers.size} contacts)!", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Restore error: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun loadSavedData() {
        val prefs = getSharedPreferences("PatniSenderPrefs", Context.MODE_PRIVATE)
        val fullJson = prefs.getString("full_backup_json", null)
        if (fullJson != null) {
            try {
                parseBackupJson(fullJson)
                return
            } catch (_: Exception) { }
        }
        // Migrate old v2.1 data if present
        val oldCustStr = prefs.getString("customers", null) ?: return
        try {
            val arr = JSONArray(oldCustStr)
            allCustomers.clear()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val grp = obj.optString("group", "No Group")
                val gList = if (grp.isNotBlank() && grp != "No Group") mutableListOf(grp) else mutableListOf()
                allCustomers.add(CustomerItem(obj.getString("id"), obj.getString("name"), obj.getString("phone"), gList, obj.optBoolean("selected", false)))
            }
        } catch (_: Exception) { }
    }

    private fun parseBackupJson(jsonStr: String) {
        val rootObj = JSONObject(jsonStr)
        val gArr = rootObj.optJSONArray("groups")
        if (gArr != null) {
            groupList.clear()
            for (i in 0 until gArr.length()) groupList.add(gArr.getString(i))
            if (!groupList.contains("No Group")) groupList.add(0, "No Group")
            if (!groupList.contains("All")) groupList.add(1, "All")
        }
        val cArr = rootObj.optJSONArray("customers")
        if (cArr != null) {
            allCustomers.clear()
            for (i in 0 until cArr.length()) {
                val obj = cArr.getJSONObject(i)
                val grps = mutableListOf<String>()
                val cgArr = obj.optJSONArray("groups")
                if (cgArr != null) {
                    for (j in 0 until cgArr.length()) grps.add(cgArr.getString(j))
                }
                allCustomers.add(CustomerItem(obj.getString("id"), obj.getString("name"), obj.getString("phone"), grps, obj.optBoolean("selected", false)))
            }
        }
        val rArr = rootObj.optJSONArray("removedNonWa")
        if (rArr != null) {
            removedNonWaList.clear()
            for (i in 0 until rArr.length()) {
                val obj = rArr.getJSONObject(i)
                removedNonWaList.add(CustomerItem(obj.getString("id"), obj.getString("name"), obj.getString("phone")))
            }
        }
    }

    inner class CustomerAdapter : BaseAdapter() {
        override fun getCount(): Int = filteredCustomers.size
        override fun getItem(position: Int): Any = filteredCustomers[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val item = filteredCustomers[position]
            val card = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = makePill("#FFFFFF", "#E2E8F0", 10)
                setPadding(dp(10), dp(10), dp(10), dp(10))
            }

            val cb = CheckBox(this@MainActivity).apply {
                isChecked = item.selected
                setOnClickListener {
                    item.selected = isChecked
                    updateCountLabel()
                    saveData()
                }
            }

            val infoBox = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val nameTv = TextView(this@MainActivity).apply {
                text = item.name
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#0D2B52"))
            }
            val phoneTv = TextView(this@MainActivity).apply {
                text = "+${item.phone}"
                textSize = 11f
                setTextColor(Color.DKGRAY)
            }
            infoBox.addView(nameTv)
            infoBox.addView(phoneTv)

            // Group Badges Container (Shows multiple groups side-by-side)
            val badgesBox = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
            }
            if (item.groups.isEmpty()) {
                val badge = TextView(this@MainActivity).apply {
                    text = "No Group"
                    textSize = 10f
                    setTextColor(Color.parseColor("#475569"))
                    background = makePill("#E2E8F0", null, 6)
                    setPadding(dp(7), dp(3), dp(7), dp(3))
                }
                badgesBox.addView(badge)
            } else {
                for ((idx, grp) in item.groups.withIndex()) {
                    val bg = if (idx % 2 == 0) "#D4AF37" else "#1B4F72"
                    val fg = if (idx % 2 == 0) "#0D2B52" else "#FFFFFF"
                    val badge = TextView(this@MainActivity).apply {
                        text = grp
                        textSize = 10f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(Color.parseColor(fg))
                        background = makePill(bg, null, 6)
                        setPadding(dp(7), dp(3), dp(7), dp(3))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            leftMargin = dp(4)
                        }
                    }
                    badgesBox.addView(badge)
                }
            }

            card.addView(cb)
            card.addView(infoBox)
            card.addView(badgesBox)
            card.setOnClickListener {
                item.selected = !item.selected
                cb.isChecked = item.selected
                updateCountLabel()
                saveData()
            }
            return card
        }
    }
}