package com.dg.playscreen

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Locale

data class DvbChannel(
    var index: Int,
    val rawIdent: String,
    val provider: String,
    val serviceId: String,
    val satName: String,
    val freq: String,
    val pol: String,
    val symRate: String,
    val dvbSystem: String,
    val modulation: String,
    val fec: String,
    val isScrambled: Boolean,
    val isHd: Boolean,
    val vPid: String,
    val aPid: String,
    val isFav: Boolean = false,
    val isLocked: Boolean = false
)

class ChannelAdapter(
    private val items: MutableList<DvbChannel>,
    private val onDoubleClickPlay: (DvbChannel) -> Unit,
    private val onOptionsClick: (DvbChannel) -> Unit
) : RecyclerView.Adapter<ChannelAdapter.ViewHolder>() {

    var activeProgramId: String = ""
    private var lastClickTime: Long = 0
    private var lastClickedPos: Int = -1

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvChNum: TextView = view.findViewById(R.id.tvChNum)
        val tvChIdent: TextView = view.findViewById(R.id.tvChIdent)
        val tvChIcons: TextView = view.findViewById(R.id.tvChIcons)
        val tvChMeta: TextView = view.findViewById(R.id.tvChMeta)
        val btnChOptions: Button = view.findViewById(R.id.btnChOptions)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_channel, parent, false)
        return ViewHolder(v)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val ch = items[position]
        val isPlayingNow = ch.serviceId == activeProgramId && activeProgramId.isNotEmpty()

        holder.tvChNum.text = if (isPlayingNow) "▶ ${String.format(Locale.US, "%04d", ch.index)}" else String.format(Locale.US, "%04d", ch.index)
        holder.tvChIdent.text = ch.rawIdent
        holder.tvChIdent.setTextColor(if (isPlayingNow) 0xFF38BDF8.toInt() else 0xFFFFFFFF.toInt())

        val icons = buildString {
            if (ch.isScrambled) append("💲 ")
            if (ch.isFav) append("❤️ ")
            if (ch.isLocked) append("🔒 ")
        }.trim()
        holder.tvChIcons.text = if (icons.isNotEmpty()) icons else "FTA"
        val satPart = if (ch.satName.isNotEmpty()) "${ch.satName} • " else ""
        holder.tvChMeta.text = "$satPart${ch.dvbSystem}"

        holder.itemView.setOnClickListener {
            val now = System.currentTimeMillis()
            if (lastClickedPos == position && (now - lastClickTime) < 450) {
                onDoubleClickPlay(ch)
                lastClickTime = 0
            } else {
                lastClickTime = now
                lastClickedPos = position
            }
        }
        holder.btnChOptions.setOnClickListener { onOptionsClick(ch) }
    }

    override fun getItemCount(): Int = items.size
}


class ChannelsActivity : AppCompatActivity() {
    private lateinit var tvTitle: TextView
    private lateinit var tvStatus: TextView
    private lateinit var rvChannels: RecyclerView
    private lateinit var etSearch: EditText
    private lateinit var btnToggleTvRadio: Button
    private lateinit var btnSelectSatFilter: Button

    private lateinit var btnTabChannels: Button
    private lateinit var btnTabRemote: Button
    private lateinit var btnTabSatFinder: Button
    private lateinit var layoutChannelsTab: LinearLayout
    private lateinit var layoutRemoteTab: ScrollView
    private lateinit var layoutSatFinderTab: LinearLayout

    private lateinit var tvSatFinderSatName: TextView
    private lateinit var tvSatFinderFreq: TextView
    private lateinit var tvSatFinderDb: TextView
    private lateinit var pbSatSignal: ProgressBar
    private lateinit var pbSatQuality: ProgressBar
    private lateinit var tvSatStrengthVal: TextView
    private lateinit var tvSatQualityVal: TextView

    private var isBeepActive = false
    private var toneGenerator: ToneGenerator? = null

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var tcpSocket: Socket? = null
    private var outputStream: OutputStream? = null
    private var inputStream: InputStream? = null

    private val allChannels = mutableListOf<DvbChannel>()
    private val filteredChannels = mutableListOf<DvbChannel>()
    private val discoveredSatellites = mutableListOf<String>()
    private var selectedSatFilter: String = "ALL"
    private var isRadioMode: Boolean = false
    private var currentIp: String = ""
    private lateinit var adapter: ChannelAdapter
    private var monitorJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_channels)

        val ip = intent.getStringExtra("IP") ?: ""
        if (ip.isEmpty()) { finish(); return }
        currentIp = ip.split(":")[0]
        val port = ip.split(":").getOrNull(1)?.toIntOrNull() ?: 20000

        tvTitle = findViewById(R.id.tvTitle)
        tvStatus = findViewById(R.id.tvStatus)
        rvChannels = findViewById(R.id.rvChannels)
        etSearch = findViewById(R.id.etSearchChannel)
        btnToggleTvRadio = findViewById(R.id.btnToggleTvRadio)
        btnSelectSatFilter = findViewById(R.id.btnSelectSatFilter)

        btnTabChannels = findViewById(R.id.btnTabChannels)
        btnTabRemote = findViewById(R.id.btnTabRemote)
        btnTabSatFinder = findViewById(R.id.btnTabSatFinder)
        layoutChannelsTab = findViewById(R.id.layoutChannelsTab)
        layoutRemoteTab = findViewById(R.id.layoutRemoteTab)
        layoutSatFinderTab = findViewById(R.id.layoutSatFinderTab)

        tvSatFinderSatName = findViewById(R.id.tvSatFinderSatName)
        tvSatFinderFreq = findViewById(R.id.tvSatFinderFreq)
        tvSatFinderDb = findViewById(R.id.tvSatFinderDb)
        pbSatSignal = findViewById(R.id.pbSatSignal)
        pbSatQuality = findViewById(R.id.pbSatQuality)
        tvSatStrengthVal = findViewById(R.id.tvSatStrengthVal)
        tvSatQualityVal = findViewById(R.id.tvSatQualityVal)

        try { toneGenerator = ToneGenerator(AudioManager.STREAM_MUSIC, 90) } catch (_: Throwable) {}

                adapter = ChannelAdapter(
            filteredChannels,
            onDoubleClickPlay = { ch -> switchChannelOnStb(ch) },
            onOptionsClick = { ch -> showPlayerDialog(ch) }
        )
        rvChannels.layoutManager = LinearLayoutManager(this)
        rvChannels.adapter = adapter

        fun selectTab(tab: Int) {
            layoutChannelsTab.visibility = if (tab == 0) View.VISIBLE else View.GONE
            layoutRemoteTab.visibility = if (tab == 1) View.VISIBLE else View.GONE
            layoutSatFinderTab.visibility = if (tab == 2) View.VISIBLE else View.GONE
            btnTabChannels.setBackgroundColor(if (tab == 0) 0xFF0284C7.toInt() else 0xFF1E293B.toInt())
            btnTabRemote.setBackgroundColor(if (tab == 1) 0xFF0284C7.toInt() else 0xFF1E293B.toInt())
            btnTabSatFinder.setBackgroundColor(if (tab == 2) 0xFF0284C7.toInt() else 0xFF1E293B.toInt())
            if (tab == 2) startSatfinderPolling()
        }

        btnTabChannels.setOnClickListener { selectTab(0) }
        btnTabRemote.setOnClickListener { selectTab(1) }
        btnTabSatFinder.setOnClickListener { selectTab(2) }

        btnToggleTvRadio.setOnClickListener {
            isRadioMode = !isRadioMode
            btnToggleTvRadio.text = if (isRadioMode) "RADIO" else "TV"
            btnToggleTvRadio.setBackgroundColor(if (isRadioMode) 0xFFD97706.toInt() else 0xFF0284C7.toInt())
            connectAndFetchChannels(port)
        }

        btnSelectSatFilter.setOnClickListener {
            val options = mutableListOf("Toutes les chaînes (All)")
            options.addAll(discoveredSatellites)
            AlertDialog.Builder(this)
                .setTitle("Sélectionner un Satellite")
                .setItems(options.toTypedArray()) { _, which ->
                    selectedSatFilter = if (which == 0) "ALL" else options[which]
                    btnSelectSatFilter.text = "$selectedSatFilter ▾"
                    applyChannelFilters(etSearch.text.toString())
                }
                .show()
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) { applyChannelFilters(s.toString()) }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        })

        findViewById<Button>(R.id.btnToggleBeep).setOnClickListener {
            isBeepActive = !isBeepActive
            val btn = it as Button
            btn.text = if (isBeepActive) "Disable Audio Beep" else "Enable Audio Beep"
            btn.setBackgroundColor(if (isBeepActive) 0xFFDC2626.toInt() else 0xFF0284C7.toInt())
        }

                      // Standard ALi / G-MScreen & GX Remote Key Map (Verified)
      bindRemoteKey(R.id.btnPower, 42)
      bindRemoteKey(R.id.btnMute, 23)
      bindRemoteKey(R.id.btnTvRadio, 22)
      bindRemoteKey(R.id.btnRecall, 27)

      bindRemoteKey(R.id.btnSat, 30)
      bindRemoteKey(R.id.btnFav, 33)
      bindRemoteKey(R.id.btnEpg, 32)
      bindRemoteKey(R.id.btnFind, 39)

      // Color Keys (Red, Green, Yellow, Blue)
      bindRemoteKey(R.id.btnRed, 8)
      bindRemoteKey(R.id.btnGreen, 9)
      bindRemoteKey(R.id.btnYellow, 10)
      bindRemoteKey(R.id.btnBlue, 11)

      bindRemoteKey(R.id.btnNum0, 12)
      bindRemoteKey(R.id.btnNum1, 13)
      bindRemoteKey(R.id.btnNum2, 14)
      bindRemoteKey(R.id.btnNum3, 15)
      bindRemoteKey(R.id.btnNum4, 16)
      bindRemoteKey(R.id.btnNum5, 17)
      bindRemoteKey(R.id.btnNum6, 18)
      bindRemoteKey(R.id.btnNum7, 19)
      bindRemoteKey(R.id.btnNum8, 20)
      bindRemoteKey(R.id.btnNum9, 21)

      bindRemoteKey(R.id.btnAudio, 8)
      bindRemoteKey(R.id.btnSub, 31)

      bindRemoteKey(R.id.btnMenu, 6)
      bindRemoteKey(R.id.btnExit, 7)
      bindRemoteKey(R.id.btnInfo, 11)
      bindRemoteKey(R.id.btnPage, 36) // F1

      // Navigation Arrows (Mapped to ALi 1=Up, 2=Down, 3=Left, 4=Right)
      bindRemoteKey(R.id.btnUp, 1)
      bindRemoteKey(R.id.btnDown, 2)
      bindRemoteKey(R.id.btnLeft, 3)
      bindRemoteKey(R.id.btnRight, 4)
      bindRemoteKey(R.id.btnOk, 5)

      // Volume & Channel Keys
      bindRemoteKey(R.id.btnVolUp, 4)
      bindRemoteKey(R.id.btnVolDown, 3)
      bindRemoteKey(R.id.btnChUp, 1)
      bindRemoteKey(R.id.btnChDown, 2)


        connectAndFetchChannels(port)
    }

    private fun bindRemoteKey(buttonId: Int, keyCode: Int) {
        findViewById<Button>(buttonId)?.setOnClickListener {
            scope.launch { sendRawXml("{\"request\":\"1040\",\"array\":[{\"KeyValue\":\"$keyCode\"}]}") }
        }
    }

    private fun applyChannelFilters(query: String) {
        val q = query.lowercase().trim()
        filteredChannels.clear()
        filteredChannels.addAll(allChannels.filter { ch ->
            val matchesSat = when (selectedSatFilter) {
                "ALL" -> true
                else -> ch.satName == selectedSatFilter
            }
            val matchesText = q.isEmpty() || ch.rawIdent.lowercase().contains(q) || ch.satName.lowercase().contains(q)
            matchesSat && matchesText
        })
        adapter.notifyDataSetChanged()
    }


        private fun connectAndFetchChannels(port: Int) {
        updateStatus("Connecting to $currentIp:$port...")
        scope.launch {
            try {
                tcpSocket?.close()
                val s = Socket(); s.connect(InetSocketAddress(currentIp, port), 5000); s.soTimeout = 5000
                tcpSocket = s; outputStream = s.getOutputStream(); inputStream = s.getInputStream()
                val out = outputStream!!; val inStr = inputStream!!

                out.write(wrapGmScreenPacket("{\"request\":\"998\",\"ClientType\":\"0\",\"MobileType\":\"Android\",\"AppVersion\":\"1.0\"}"))
                out.flush(); delay(300); drainSocketBuffer(inStr)

                out.write(wrapGmScreenPacket("{\"request\":\"15\"}")); out.flush()
                val handshakeReply = readGmScreenResponse(inStr); drainSocketBuffer(inStr)
                val deviceName = Regex("\"ProductName\"\\s*:\\s*\"([^\"]+)\"").find(handshakeReply)?.groupValues?.get(1) ?: "ALi STB"
                withContext(Dispatchers.Main) { tvTitle.text = deviceName }

                val satMap = linkedMapOf<String, String>()
                val uniqueSatList = mutableListOf<String>()
                out.write(wrapGmScreenPacket("{\"request\":\"22\",\"FromIndex\":0,\"ToIndex\":250}"))
                out.flush()
                delay(800)
                val satReply = readGmScreenResponse(inStr)
                drainSocketBuffer(inStr)

                fun formatSatDisplayName(rawName: String, angleRaw: String, cleanIdx: String): String {
                    val angleVal = angleRaw.toIntOrNull()
                    val angleStr = if (angleVal != null && angleVal != 0) {
                        val deg = Math.abs(angleVal) / 10.0
                        val dir = if (angleVal > 0) "E" else "W"
                        " (${deg}$dir)"
                    } else if (angleRaw.isNotEmpty() && angleRaw != "0") {
                        " ($angleRaw)"
                    } else {
                        ""
                    }
                    var display = "$rawName$angleStr"
                    // إذا بقي الاسم متطابقاً 100% حتى مع الدرجة، نضيف رقم القمر للتمييز
                    if (uniqueSatList.contains(display)) {
                        display = "$display #$cleanIdx"
                    }
                    return display
                }

                try {
                    val startArr = satReply.indexOf('[')
                    val endArr = satReply.lastIndexOf(']')
                    if (startArr != -1 && endArr > startArr) {
                        val jsonArr = org.json.JSONArray(satReply.substring(startArr, endArr + 1))
                        for (i in 0 until jsonArr.length()) {
                            val obj = jsonArr.getJSONObject(i)
                            val rawIdx = obj.optString("SatIndex", i.toString()).trim()
                            val cleanIdx = (rawIdx.toIntOrNull() ?: i).toString()
                            val sName = obj.optString("SatName", "").trim()
                            val sAngle = obj.optString("SatAngle", obj.optString("Angle", "")).trim()
                            if (sName.isNotEmpty() && !satMap.containsKey(cleanIdx)) {
                                val fullDisplayName = formatSatDisplayName(sName, sAngle, cleanIdx)
                                satMap[cleanIdx] = fullDisplayName
                                satMap[rawIdx] = fullDisplayName
                                uniqueSatList.add(fullDisplayName)
                            }
                        }
                    }
                } catch (_: Exception) {}

                val satRegex = Regex("\\{[^{}]*\"SatName\"[^{}]*\\}")
                for (m in satRegex.findAll(satReply)) {
                    val sObj = m.value
                    val rawIdx = Regex("\"SatIndex\"\\s*:\\s*\"?([^\",}]+)\"?").find(sObj)?.groupValues?.get(1)?.trim() ?: ""
                    val cleanIdx = (rawIdx.toIntOrNull() ?: continue).toString()
                    val sName = Regex("\"SatName\"\\s*:\\s*\"([^\"]+)\"").find(sObj)?.groupValues?.get(1)?.trim() ?: ""
                    val sAngle = Regex("\"(?:SatAngle|Angle)\"\\s*:\\s*\"?([^\",}]+)\"?").find(sObj)?.groupValues?.get(1)?.trim() ?: ""
                    if (sName.isNotEmpty() && !satMap.containsKey(cleanIdx)) {
                        val fullDisplayName = formatSatDisplayName(sName, sAngle, cleanIdx)
                        satMap[cleanIdx] = fullDisplayName
                        satMap[rawIdx] = fullDisplayName
                        uniqueSatList.add(fullDisplayName)
                    }
                }

                discoveredSatellites.clear()
                discoveredSatellites.addAll(uniqueSatList)

                val fetchedList = mutableListOf<DvbChannel>()
                var fromIndex = 0; val step = 500; var hasMore = true
                val tvStateVal = if (isRadioMode) 1 else 0

                while (hasMore && fromIndex < 6000) {
                    drainSocketBuffer(inStr)
                    val cmd = "{\"request\":\"0\",\"TvState\":$tvStateVal,\"FromIndex\":$fromIndex,\"ToIndex\":${fromIndex + step - 1}}"
                    out.write(wrapGmScreenPacket(cmd)); out.flush(); delay(400)
                    val chReply = readGmScreenResponse(inStr)
                    if (chReply.isEmpty()) break
                    val batch = parseGmScreenChannels(chReply, fetchedList.size, satMap)
                    if (batch.isEmpty()) hasMore = false else {
                        fetchedList.addAll(batch)
                        withContext(Dispatchers.Main) { updateStatus("Loaded ${fetchedList.size} Channels...") }
                        if (batch.size < step) hasMore = false else fromIndex += step
                    }
                }

                withContext(Dispatchers.Main) {
                    allChannels.clear(); allChannels.addAll(fetchedList)
                    applyChannelFilters("")
                    updateStatus("Ready: ${fetchedList.size} Channels • ${discoveredSatellites.size} Satellites")
                                        startChannelSyncPolling()

                }
            } catch (e: Exception) { withContext(Dispatchers.Main) { updateStatus("Error: ${e.message}") } }
        }
    }

    private fun parseGmScreenChannels(data: String, startOffset: Int, satMap: Map<String, String> = emptyMap()): List<DvbChannel> {
        val list = mutableListOf<DvbChannel>()
        var idx = startOffset + 1
        try {
            val startArr = data.indexOf('[')
            val endArr = data.lastIndexOf(']')
            if (startArr != -1 && endArr > startArr) {
                val jsonArr = org.json.JSONArray(data.substring(startArr, endArr + 1))
                for (i in 0 until jsonArr.length()) {
                    val obj = jsonArr.getJSONObject(i)
                    val name = obj.optString("ServiceName", "").trim()
                    if (name.isEmpty()) continue

                    val progId = obj.optString("ProgramId", obj.optString("ServiceID", "$idx")).trim()
                    val isScrambled = obj.optString("Scramble", "0") == "1" || obj.optInt("Scramble", 0) == 1

                    var satIdxStr = obj.optString("SatIndex", "").trim()
                    if (satIdxStr.isEmpty() && progId.length >= 4) {
                        satIdxStr = progId.substring(0, 4)
                    }
                    val satIdxClean = (satIdxStr.toIntOrNull() ?: 0).toString()

                    val satName = satMap[satIdxClean]
                        ?: satMap[satIdxStr]
                        ?: "Satellite $satIdxClean"

                    list.add(
                        DvbChannel(
                            idx++,
                            name,
                            satName,
                            progId,
                            satName,
                            "",
                            "",
                            "",
                            "DVB-S2",
                            "8PSK",
                            "3/4",
                            isScrambled,
                            name.contains("HD", true),
                            "0",
                            "0"
                        )
                    )
                }
            }
        } catch (_: Exception) {}
        return list
    }

    private fun wrapGmScreenPacket(payloadStr: String): ByteArray {
        val payloadBytes = payloadStr.toByteArray(Charsets.UTF_8)
        val header = String.format(Locale.US, "Start%07dEnd", payloadBytes.size).toByteArray(Charsets.US_ASCII)
        return header + payloadBytes
    }

    private fun drainSocketBuffer(inStr: InputStream) {
        try { val dump = ByteArray(8192); while (inStr.available() > 0) { inStr.read(dump); Thread.sleep(30) } } catch (_: Exception) {}
    }

    private fun readGmScreenResponse(inStream: InputStream): String {
        val allBytes = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16384)
        var expectedPayloadSize = -1; var headerEndOffset = -1; var idleAttempts = 0; var lastReadTime = System.currentTimeMillis()
        while (idleAttempts < 20) {
            try {
                if (inStream.available() > 0) {
                    val r = inStream.read(buf); if (r <= 0) break
                    allBytes.write(buf, 0, r); idleAttempts = 0; lastReadTime = System.currentTimeMillis()
                    val currentData = allBytes.toByteArray()
                    if (expectedPayloadSize == -1) {
                        val strCheck = String(currentData, 0, minOf(currentData.size, 128), Charsets.ISO_8859_1)
                        val match = Regex("Start(\\d{7})End").find(strCheck)
                        if (match != null) { expectedPayloadSize = match.groupValues[1].toIntOrNull() ?: -1; headerEndOffset = match.range.last + 1 }
                    }
                    if (expectedPayloadSize > 0 && headerEndOffset > 0 && currentData.size >= headerEndOffset + expectedPayloadSize) break
                } else {
                    if (System.currentTimeMillis() - lastReadTime > 1500) break
                    Thread.sleep(50); idleAttempts++
                }
            } catch (_: Exception) { break }
        }
        val raw = allBytes.toByteArray(); if (raw.isEmpty()) return ""
        val searchStart = if (headerEndOffset > 0) headerEndOffset else 0
        for (i in searchStart until raw.size - 1) {
            if (raw[i] == 0x78.toByte() && (raw[i + 1] == 0x9C.toByte() || raw[i + 1] == 0xDA.toByte() || raw[i + 1] == 0x01.toByte() || raw[i + 1] == 0x5E.toByte())) {
                try {
                    val inflater = java.util.zip.Inflater(); inflater.setInput(raw, i, raw.size - i)
                    val out = java.io.ByteArrayOutputStream(); val tmp = ByteArray(8192)
                    while (!inflater.finished()) { val count = inflater.inflate(tmp); if (count == 0) { if (inflater.needsInput()) break }; out.write(tmp, 0, count) }
                    inflater.end(); val unzipped = out.toString("UTF-8"); if (unzipped.isNotEmpty()) return unzipped
                } catch (_: Exception) {}
            }
        }
        return if (searchStart < raw.size) String(raw, searchStart, raw.size - searchStart, Charsets.UTF_8) else String(raw, Charsets.UTF_8)
    }

    private fun startSatfinderPolling() {
        monitorJob?.cancel()
        monitorJob = scope.launch {
            while (isActive) {
                try {
                    sendRawXml("{\"request\":\"403\"}")
                    delay(300)
                    var strength = 0; var quality = 0
                    val inStr = inputStream
                    if (inStr != null && inStr.available() > 0) {
                        val reply = readGmScreenResponse(inStr)
                        strength = Regex("\"Strength\"\\s*:\\s*\"?(\\d+)\"?", RegexOption.IGNORE_CASE).find(reply)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                        quality = Regex("\"Quality\"\\s*:\\s*\"?(\\d+)\"?", RegexOption.IGNORE_CASE).find(reply)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    }
                    val dbStr = String.format(Locale.US, "%.1f dB", quality * 0.175)
                    if (isBeepActive && quality > 30) { try { toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 80) } catch (_: Throwable) {} }
                    withContext(Dispatchers.Main) {
                        pbSatSignal.progress = strength
                        pbSatQuality.progress = quality
                        tvSatStrengthVal.text = "$strength%"
                        tvSatQualityVal.text = "$quality%"
                        tvSatFinderDb.text = dbStr
                        val dbColor = when { quality >= 65 -> 0xFF22C55E.toInt(); quality >= 40 -> 0xFFEAB308.toInt(); else -> 0xFFEF4444.toInt() }
                        tvSatFinderDb.setTextColor(dbColor)
                    }
                } catch (_: Throwable) {}
                delay(1000)
            }
        }
    }

    private fun sendRawXml(cmd: String) {
        try {
            val out = outputStream ?: return
            out.write(wrapGmScreenPacket(cmd)); out.flush()
        } catch (_: Throwable) {}
    }

        private fun showPlayerDialog(ch: DvbChannel) {
        val options = arrayOf(
            "📺 Switch Channel on TV (STB)",
            "📱 Watch Stream on Phone",
            "ℹ️ Channel Info"
        )

        AlertDialog.Builder(this)
            .setTitle("${String.format(Locale.US, "%04d", ch.index)} • ${ch.rawIdent}")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> switchChannelOnStb(ch)
                    1 -> streamChannelToPhone(ch)
                    2 -> showChannelDetails(ch)
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

        private var channelSyncJob: Job? = null

            private fun switchChannelOnStb(ch: DvbChannel) {
        updateStatus("Switching STB to: ${ch.rawIdent}...")
        scope.launch {
            try {
                val tvStateVal = if (isRadioMode) 1 else 0
                val progIndex = ch.index - 1
                // 1. Direct G-MScreen JSON command (ALi & GX compatible)
                val cmd1 = "{\"request\":\"101\",\"TvState\":$tvStateVal,\"array\":[{\"ProgramId\":\"${ch.serviceId}\",\"ProgramIndex\":$progIndex}]}"
                sendRawXml(cmd1)
                delay(150)

                // 2. Fallback: Dial channel number directly via verified ALi digit keys (0=12 .. 9=21) + OK(5)
                val digits = ch.index.toString()
                for (d in digits) {
                    val keyVal = 12 + (d - '0')
                    sendRawXml("{\"request\":\"1040\",\"array\":[{\"KeyValue\":\"$keyVal\"}]}")
                    delay(120)
                }
                sendRawXml("{\"request\":\"1040\",\"array\":[{\"KeyValue\":\"5\"}]}")

                withContext(Dispatchers.Main) {
                    adapter.activeProgramId = ch.serviceId
                    adapter.notifyDataSetChanged()
                    updateStatus("Playing on TV: ${ch.rawIdent} (${ch.satName})")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    updateStatus("Switch failed: ${e.message}")
                }
            }
        }
    }

        private fun startChannelSyncPolling() {
        channelSyncJob?.cancel()
        channelSyncJob = scope.launch {
            while (isActive) {
                try {
                    if (layoutSatFinderTab.visibility != View.VISIBLE) {
                        val inStr = inputStream
                        val out = outputStream
                        if (inStr != null && out != null) {
                            // 1. Check if STB pushed an automatic channel change notification
                            if (inStr.available() > 0) {
                                val msg = readGmScreenResponse(inStr)
                                parseAndSyncReply(msg)
                            } else {
                                // 2. Query current playing channel (Request 3 & 1 in ALi/GX G-MScreen)
                                out.write(wrapGmScreenPacket("{\"request\":\"3\"}"))
                                out.flush()
                                delay(80)
                                if (inStr.available() > 0) {
                                    val reply = readGmScreenResponse(inStr)
                                    parseAndSyncReply(reply)
                                } else {
                                    out.write(wrapGmScreenPacket("{\"request\":\"1\"}"))
                                    out.flush()
                                    delay(80)
                                    if (inStr.available() > 0) {
                                        val reply2 = readGmScreenResponse(inStr)
                                        parseAndSyncReply(reply2)
                                    }
                                }
                            }
                        }
                    }
                } catch (_: Throwable) {}
                delay(350)
            }
        }
    }

        private suspend fun parseAndSyncReply(reply: String) {
        if (reply.isEmpty()) return

        // Extract any possible ID, Index, or Name used by ALi / GX firmware
        val progId = Regex("\"(?:ProgramId|ProgId|ServiceID|ProgramID|Data)\"\\s*:\\s*\"?([^\",}]+)\"?", RegexOption.IGNORE_CASE)
            .find(reply)?.groupValues?.get(1)?.trim()

        val progIdx = Regex("\"(?:ProgramIndex|ChannelIndex|Index|CurrentIndex|ServiceIndex)\"\\s*:\\s*\"?(\\d+)\"?", RegexOption.IGNORE_CASE)
            .find(reply)?.groupValues?.get(1)?.toIntOrNull()

        val srvName = Regex("\"(?:ServiceName|ChannelName|ProgramName)\"\\s*:\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
            .find(reply)?.groupValues?.get(1)?.trim()

        val matched = when {
            !progId.isNullOrEmpty() && progId != "0" ->
                allChannels.find { it.serviceId == progId || it.serviceId.endsWith(progId) }
            progIdx != null ->
                allChannels.getOrNull(progIdx) ?: allChannels.find { it.index == progIdx + 1 || it.index == progIdx }
            !srvName.isNullOrEmpty() ->
                allChannels.find { it.rawIdent.equals(srvName, ignoreCase = true) }
            else -> null
        }

        if (matched != null) {
            if (matched.serviceId != adapter.activeProgramId) {
                withContext(Dispatchers.Main) {
                    adapter.activeProgramId = matched.serviceId
                    adapter.notifyDataSetChanged()
                    updateStatus("STB Active: ${matched.rawIdent} (${matched.satName})")
                    val posInFiltered = filteredChannels.indexOfFirst { it.serviceId == matched.serviceId }
                    if (posInFiltered != -1) {
                        rvChannels.smoothScrollToPosition(posInFiltered)
                    }
                }
            }
        } else {
            // Show raw STB notification in status bar so we can see its exact format
            val cleanPreview = reply.replace("\n", " ").take(85)
            withContext(Dispatchers.Main) {
                updateStatus("STB Msg: $cleanPreview")
            }
        }
    }

                                           private fun streamChannelToPhone(ch: DvbChannel) {
        updateStatus("Fetching stream params: ${ch.rawIdent}...")
        scope.launch {
            try {
                val tvStateStr = if (isRadioMode) "1" else "0"
                val out = outputStream
                val inStr = inputStream
                var reply104 = ""
                var reply1009 = ""

                if (out != null && inStr != null) {
                    drainSocketBuffer(inStr)
                    // Step 1: Request 104 (returns full channel tuning & PID JSON)
                    out.write(wrapGmScreenPacket("{\"ProgramId\":\"${ch.serviceId}\",\"request\":\"104\"}"))
                    out.flush()
                    delay(200)
                    reply104 = readGmScreenResponse(inStr)

                    // Step 2: Request 1009 (activates ALi feng stream session)
                    out.write(wrapGmScreenPacket("{\"array\":[{\"ProgramId\":\"${ch.serviceId}\",\"TvState\":\"$tvStateStr\"}],\"request\":\"1009\"}"))
                    out.flush()
                    delay(250)
                    reply1009 = readGmScreenResponse(inStr)
                }

                val combinedJson = "$reply104 $reply1009"
                fun extractParam(keys: List<String>, fallback: String): String {
                    for (k in keys) {
                        val m = Regex("\"$k\"\\s*:\\s*\"?([^\",}\\]]+)\"?", RegexOption.IGNORE_CASE).find(combinedJson)
                        val v = m?.groupValues?.get(1)?.trim()
                        if (!v.isNullOrEmpty() && v != "0") return v
                    }
                    return fallback
                }

                val aliSatId = ch.serviceId.take(4).toIntOrNull()?.toString() ?: "1"
                val cleanFreq = extractParam(listOf("Freq", "Frequency", "TpFreq"), ch.freq.replace(Regex("[^0-9]"), "")).ifEmpty { "11059" }
                val cleanSr = extractParam(listOf("SymRate", "SymbolRate", "SR"), ch.symRate.replace(Regex("[^0-9]"), "")).ifEmpty { "27500" }
                val polRaw = extractParam(listOf("Pol", "Polarization", "Polar"), ch.pol)
                val cleanPol = if (polRaw.startsWith("V", ignoreCase = true) || polRaw == "1") "v" else "h"
                val msysRaw = extractParam(listOf("DvbSystem", "System", "ModulationSystem"), ch.dvbSystem)
                val msys = if (msysRaw.contains("2")) "dvbs2" else "dvbs"
                val mtype = if (msys == "dvbs2") "8psk" else "qpsk"
                val fec = extractParam(listOf("Fec", "FEC"), "3")
                val vPid = extractParam(listOf("VideoPid", "VPid", "vpid"), ch.vPid).ifEmpty { "512" }
                val aPid = extractParam(listOf("AudioPid", "APid", "apid"), ch.aPid).ifEmpty { "4112" }
                val pmt = extractParam(listOf("PmtPid", "PMT", "pmt"), "2048")
                val progNum = extractParam(listOf("ServiceId", "ProgNumber", "Sid"), "1")
                val pids = "$vPid,$aPid,8191,0,$pmt"

                val aliRtspUrl = "rtsp://$currentIp:554/?alisatid=$aliSatId&freq=$cleanFreq&pol=$cleanPol&msys=$msys&mtype=$mtype&ro=0.35&plts=on&sr=$cleanSr&fec=$fec&camode=1&vpid=$vPid&apid=$aPid&ttxpid=8191&subtpid=0&pmt=$pmt&prognumber=$progNum&pids=$pids"

                withContext(Dispatchers.Main) {
                    adapter.activeProgramId = ch.serviceId
                    adapter.notifyDataSetChanged()
                    updateStatus("Streaming: ${ch.rawIdent}")

                    val playerIntent = Intent(this@ChannelsActivity, PlayerActivity::class.java).apply {
                        putExtra("CHANNEL_NAME", "${String.format(Locale.US, "%04d", ch.index)} • ${ch.rawIdent}")
                        putExtra("STREAM_URL", aliRtspUrl)
                        putExtra("RAW_REPLY", combinedJson.take(120))
                        putExtra("STB_IP", currentIp)
                        putExtra("PROGRAM_ID", ch.serviceId)
                    }
                    startActivity(playerIntent)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    updateStatus("Stream error: ${e.message}")
                }
            }
        }
    }

    private fun showChannelDetails(ch: DvbChannel) {
        val info = """
            Channel Name: ${ch.rawIdent}
            Channel Number: ${ch.index}
            Satellite: ${ch.satName}
            Program ID: ${ch.serviceId}
            Encryption: ${if (ch.isScrambled) "Scrambled ($)" else "Free To Air (FTA)"}
            Quality: ${if (ch.isHd) "HD" else "SD"}
        """.trimIndent()

        AlertDialog.Builder(this)
            .setTitle("Channel Details")
            .setMessage(info)
            .setPositiveButton("OK", null)
            .show()
    }
        private fun updateStatus(msg: String) {
        runOnUiThread { tvStatus.text = msg }
    }

    override fun onDestroy() {
        super.onDestroy()
        channelSyncJob?.cancel()
        monitorJob?.cancel()
        scope.cancel()
        try { tcpSocket?.close() } catch (_: Throwable) {}
        try { toneGenerator?.release() } catch (_: Throwable) {}
    }
}
