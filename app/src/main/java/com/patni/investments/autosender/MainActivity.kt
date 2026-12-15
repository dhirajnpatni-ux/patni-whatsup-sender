package com.patni.investments.autosender

import android.Manifest
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.OpenableColumns
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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
    var group: String = "No Group",
    var selected: Boolean = false
)

class MainActivity : AppCompatActivity() {

    private val allCustomers = mutableListOf<CustomerItem>()
    private val filteredCustomers = mutableListOf<CustomerItem>()
    private val groupList = mutableListOf("No Group", "All", "Mutual Fund", "Insurance", "VIP")
    private var currentGroup = "No Group"
    private var searchQuery = ""
    private var targetPackage = "com.whatsapp.w4b"

    private var stagedMediaFile: File? = null
    private var stagedMimeType: String = "*/*"

    private lateinit var groupSpinner: Spinner
    private lateinit var searchInput: EditText
    private lateinit var selectAllCheck: CheckBox
    private lateinit var countLabel: TextView
    private lateinit var listView: ListView
    private lateinit var messageInput: EditText
    private lateinit var mediaLabel: TextView
    private lateinit var delayInput: EditText
    private lateinit var statusLabel: TextView
    private lateinit var startBtn: Button
    private lateinit var stopBtn: Button
    private lateinit var adapter: CustomerAdapter

    private val handler = Handler(Looper.getMainLooper())
    private var sendingQueue = mutableListOf<CustomerItem>()
    private var currentIndex = 0
    private var isRunning = false

    private val mediaPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) copyUriToCache(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadSavedData()
        buildUI()
        refreshList()
    }

    private fun buildUI() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F4F6F9"))
            setPadding(24, 24, 24, 24)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D2B52"))
            setPadding(28, 24, 28, 24)
        }
        val title = TextView(this).apply {
            text = "PATNI INVESTMENTS - WASHIM"
            setTextColor(Color.parseColor("#D4AF37"))
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
        }
        val subtitle = TextView(this).apply {
            text = "WhatsApp Business Bulk Sender | 9175303000"
            setTextColor(Color.WHITE)
            textSize = 12f
        }
        header.addView(title)
        header.addView(subtitle)
        root.addView(header)

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 16, 0, 8)
        }
        val syncBtn = Button(this).apply {
            text = "Sync Contacts"
            textSize = 11f
            setBackgroundColor(Color.parseColor("#1B4F72"))
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 8 }
            setOnClickListener { checkAndSyncContacts() }
        }
        val accBtn = Button(this).apply {
            text = "Auto-Send ON"
            textSize = 11f
            setBackgroundColor(Color.parseColor("#1E8449"))
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = 8 }
            setOnClickListener {
                Toast.makeText(this@MainActivity, "Enable 'Patni Bulk Auto-Sender'", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        val waToggleBtn = Button(this).apply {
            text = "WA Business"
            textSize = 11f
            setBackgroundColor(Color.parseColor("#128C7E"))
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                targetPackage = if (targetPackage == "com.whatsapp.w4b") "com.whatsapp" else "com.whatsapp.w4b"
                text = if (targetPackage == "com.whatsapp.w4b") "WA Business" else "Normal WA"
                Toast.makeText(this@MainActivity, "Selected: $text", Toast.LENGTH_SHORT).show()
            }
        }
        topRow.addView(syncBtn)
        topRow.addView(accBtn)
        topRow.addView(waToggleBtn)
        root.addView(topRow)

        val groupRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 6, 0, 6)
        }
        groupSpinner = Spinner(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f)
        }
        updateGroupSpinner()
        groupSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                currentGroup = groupList[pos]
                refreshList()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        val addGroupBtn = Button(this).apply {
            text = "+ Group"
            textSize = 11f
            setOnClickListener { showCreateGroupDialog() }
        }
        val moveGroupBtn = Button(this).apply {
            text = "Move Selected"
            textSize = 11f
            setOnClickListener { showMoveToGroupDialog() }
        }
        groupRow.addView(groupSpinner)
        groupRow.addView(addGroupBtn)
        groupRow.addView(moveGroupBtn)
        root.addView(groupRow)

        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        selectAllCheck = CheckBox(this).apply {
            text = "All"
            setOnClickListener {
                val checked = isChecked
                filteredCustomers.forEach { it.selected = checked }
                adapter.notifyDataSetChanged()
                updateCountLabel()
                saveData()
            }
        }
        searchInput = EditText(this).apply {
            hint = "Search name or number..."
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    searchQuery = s?.toString()?.trim()?.lowercase() ?: ""
                    refreshList()
                }
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            })
        }
        countLabel = TextView(this).apply {
            text = "0/0"
            setTypeface(null, Typeface.BOLD)
            setPadding(12, 0, 4, 0)
        }
        filterRow.addView(selectAllCheck)
        filterRow.addView(searchInput)
        filterRow.addView(countLabel)
        root.addView(filterRow)

        adapter = CustomerAdapter()
        listView = ListView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setBackgroundColor(Color.WHITE)
            adapter = this@MainActivity.adapter
        }
        root.addView(listView)

        messageInput = EditText(this).apply {
            hint = "Message likhein ({name} se customer ka naam aayega)..."
            minLines = 2
            maxLines = 4
            textSize = 13f
            setBackgroundColor(Color.WHITE)
            setPadding(16, 12, 16, 12)
        }
        root.addView(messageInput)

        val mediaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 8, 0, 8)
        }
        val attachBtn = Button(this).apply {
            text = "Attach Video/Photo"
            textSize = 11f
            setOnClickListener { mediaPicker.launch(arrayOf("video/*", "image/*", "application/pdf")) }
        }
        val clearMediaBtn = Button(this).apply {
            text = "X"
            textSize = 11f
            setOnClickListener {
                stagedMediaFile = null
                mediaLabel.text = "No attachment"
            }
        }
        mediaLabel = TextView(this).apply {
            text = "No attachment"
            textSize = 11f
            setPadding(8, 0, 8, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val delayLbl = TextView(this).apply {
            text = "Gap(s):"
            textSize = 11f
        }
        delayInput = EditText(this).apply {
            setText("7")
            textSize = 12f
            width = 90
            gravity = Gravity.CENTER
        }
        mediaRow.addView(attachBtn)
        mediaRow.addView(clearMediaBtn)
        mediaRow.addView(mediaLabel)
        mediaRow.addView(delayLbl)
        mediaRow.addView(delayInput)
        root.addView(mediaRow)

        statusLabel = TextView(this).apply {
            text = "Ready. Select contacts and press START."
            setTextColor(Color.parseColor("#0D2B52"))
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setPadding(0, 4, 0, 8)
        }
        root.addView(statusLabel)

        val bottomRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        startBtn = Button(this).apply {
            text = "START SENDING"
            setBackgroundColor(Color.parseColor("#25D366"))
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f).apply { rightMargin = 10 }
            setOnClickListener { startBulkSending() }
        }
        stopBtn = Button(this).apply {
            text = "STOP"
            setBackgroundColor(Color.parseColor("#C0392B"))
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { stopBulkSending() }
        }
        bottomRow.addView(startBtn)
        bottomRow.addView(stopBtn)
        root.addView(bottomRow)
        setContentView(root)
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
                if (clean.length >= 10 && !seen.contains(clean)) {
                    seen.add(clean)
                    val old = existingMap[clean]
                    val grp = if (old != null && old.group.isNotBlank()) old.group else "No Group"
                    freshList.add(CustomerItem(clean, name, clean, grp, old?.selected ?: false))
                }
            }
        }
        allCustomers.clear()
        allCustomers.addAll(freshList)
        saveData()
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

    private fun updateGroupSpinner() {
        val spAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, groupList)
        groupSpinner.adapter = spAdapter
        val idx = groupList.indexOf(currentGroup)
        if (idx >= 0) groupSpinner.setSelection(idx)
    }

    private fun showCreateGroupDialog() {
        val input = EditText(this).apply { hint = "Group Name (e.g. SIP Clients)" }
        AlertDialog.Builder(this)
            .setTitle("Naya Group Banayein")
            .setView(input)
            .setPositiveButton("Create") { _, _ ->
                val g = input.text.toString().trim()
                if (g.isNotEmpty() && !groupList.contains(g)) {
                    groupList.add(g)
                    currentGroup = g
                    updateGroupSpinner()
                    saveData()
                    refreshList()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showMoveToGroupDialog() {
        val selected = allCustomers.filter { it.selected }
        if (selected.isEmpty()) {
            Toast.makeText(this, "Pehle contacts select karein!", Toast.LENGTH_SHORT).show()
            return
        }
        val targetGroups = groupList.filter { it != "All" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("${selected.size} Contacts ko kis Group mein dalein?")
            .setItems(targetGroups) { _, which ->
                val chosen = targetGroups[which]
                selected.forEach { it.group = chosen }
                saveData()
                refreshList()
                Toast.makeText(this, "Moved to $chosen", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun refreshList() {
        filteredCustomers.clear()
        for (c in allCustomers) {
            val grp = if (c.group.isBlank()) "No Group" else c.group
            val groupMatch = (currentGroup == "All") || (grp.equals(currentGroup, ignoreCase = true))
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
            Toast.makeText(this, "Koi contact select nahi hai!", Toast.LENGTH_SHORT).show()
            return
        }
        val rawMsg = messageInput.text.toString().trim()
        if (rawMsg.isEmpty() && stagedMediaFile == null) {
            Toast.makeText(this, "Message likhein ya Video/Photo attach karein!", Toast.LENGTH_SHORT).show()
            return
        }
        sendingQueue = selected.toMutableList()
        currentIndex = 0
        isRunning = true
        processNextCustomer()
    }

    private fun stopBulkSending() {
        isRunning = false
        WhatsAppAutoService.isSendingActive = false
        handler.removeCallbacksAndMessages(null)
        statusLabel.text = "Stopped by user."
    }

    private fun processNextCustomer() {
        if (!isRunning || currentIndex >= sendingQueue.size) {
            isRunning = false
            WhatsAppAutoService.isSendingActive = false
            statusLabel.text = "Completed! Sent to ${sendingQueue.size} customers."
            Toast.makeText(this, "All messages processed!", Toast.LENGTH_LONG).show()
            return
        }
        val cust = sendingQueue[currentIndex]
        val personalMsg = messageInput.text.toString().trim().replace("{name}", cust.name, ignoreCase = true)
        statusLabel.text = "Sending [${currentIndex + 1}/${sendingQueue.size}]: ${cust.name} (${cust.phone})"
        try {
            WhatsAppAutoService.isSendingActive = true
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
            Toast.makeText(this, "Error on ${cust.name}: ${e.message}", Toast.LENGTH_SHORT).show()
        }
        currentIndex++
        val delaySec = (delayInput.text.toString().toLongOrNull() ?: 7L).coerceAtLeast(4L)
        handler.postDelayed({ processNextCustomer() }, delaySec * 1000L)
    }

    private fun saveData() {
        val prefs = getSharedPreferences("PatniSenderPrefs", Context.MODE_PRIVATE)
        val arr = JSONArray()
        for (c in allCustomers) {
            val obj = JSONObject()
            obj.put("id", c.id)
            obj.put("name", c.name)
            obj.put("phone", c.phone)
            obj.put("group", if (c.group.isBlank()) "No Group" else c.group)
            obj.put("selected", c.selected)
            arr.put(obj)
        }
        val grpArr = JSONArray(groupList)
        prefs.edit().putString("customers", arr.toString()).putString("groups", grpArr.toString()).apply()
    }

    private fun loadSavedData() {
        val prefs = getSharedPreferences("PatniSenderPrefs", Context.MODE_PRIVATE)
        val grpStr = prefs.getString("groups", null)
        if (grpStr != null) {
            val gArr = JSONArray(grpStr)
            groupList.clear()
            for (i in 0 until gArr.length()) groupList.add(gArr.getString(i))
            if (!groupList.contains("No Group")) groupList.add(0, "No Group")
        }
        val custStr = prefs.getString("customers", null) ?: return
        val arr = JSONArray(custStr)
        allCustomers.clear()
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val grp = obj.optString("group", "No Group").ifBlank { "No Group" }
            allCustomers.add(CustomerItem(obj.getString("id"), obj.getString("name"), obj.getString("phone"), grp, obj.optBoolean("selected", false)))
        }
    }

    inner class CustomerAdapter : BaseAdapter() {
        override fun getCount(): Int = filteredCustomers.size
        override fun getItem(position: Int): Any = filteredCustomers[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val item = filteredCustomers[position]
            val row = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(16, 14, 16, 14)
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
                setTextColor(Color.BLACK)
            }
            val subTv = TextView(this@MainActivity).apply {
                text = "+${item.phone}  |  [${item.group}]"
                textSize = 11f
                setTextColor(Color.DKGRAY)
            }
            infoBox.addView(nameTv)
            infoBox.addView(subTv)
            row.addView(cb)
            row.addView(infoBox)
            row.setOnClickListener {
                item.selected = !item.selected
                cb.isChecked = item.selected
                updateCountLabel()
                saveData()
            }
            return row
        }
    }
}