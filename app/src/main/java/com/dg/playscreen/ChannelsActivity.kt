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
        private lateinit var btnRefreshSync: Button
    private lateinit var btnModeTv: Button
    private lateinit var btnModeRadio: Button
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
    private val socketLock = Any()

    private val tvChannels = mutableListOf<DvbChannel>()
    private val radioChannels = mutableListOf<DvbChannel>()
    private val filteredChannels = mutableListOf<DvbChannel>()
    private val discoveredSatellites = mutableListOf<String>()
    private var selectedSatFilter: String = "ALL"
    private var isRadioMode: Boolean = false
    private var currentIp: String = ""
    private var currentPort: Int = 20000
    private var cachedDeviceName: String = "GN-2500HD HYBRID"
    private lateinit var adapter: ChannelAdapter
    private var monitorJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_channels)

        val ip = intent.getStringExtra("IP") ?: ""
        if (ip.isEmpty()) { finish(); return }
        currentIp = ip.split(":")[0]
        currentPort = ip.split(":").getOrNull(1)?.toIntOrNull() ?: 20000

        tvTitle = findViewById(R.id.tvTitle)
        tvStatus = findViewById(R.id.tvStatus)
        btnRefreshSync = findViewById(R.id.btnRefreshSync)
        rvChannels = findViewById(R.id.rvChannels)
        etSearch = findViewById(R.id.etSearchChannel)
        btnModeTv = findViewById(R.id.btnModeTv)
        btnModeRadio = findViewById(R.id.btnModeRadio)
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

        loadCachedData()
        updateModeButtons()
        applyChannelFilters("")

        fun selectTab(tab: Int) {
            layoutChannelsTab.visibility = if (tab == 0) View.VISIBLE else View.GONE
            layoutRemoteTab.visibility = if (tab == 1) View.VISIBLE else View.GONE
            layoutSatFinderTab.visibility = if (tab == 2) View.VISIBLE else View.GONE
            btnTabChannels.setBackgroundColor(if (tab == 0) 0xFF0284C7.toInt() else 0xFF1E293B.toInt())
            btnTabRemote.setBackgroundColor(if (tab == 1) 0xFF0284C7.toInt() else 0xFF1E293B.toInt())
            btnTabSatFinder.setBackgroundColor(if (tab == 2) 0xFF0284C7.toInt() else 0xFF1E293B.toInt())
            if (tab == 2) startSatfinderPolling() else monitorJob?.cancel()
        }

        btnTabChannels.setOnClickListener { selectTab(0) }
        btnTabRemote.setOnClickListener { selectTab(1) }
        btnTabSatFinder.setOnClickListener { selectTab(2) }

        btnModeTv.setOnClickListener {
            if (isRadioMode) {
                isRadioMode = false
                updateModeButtons()
                applyChannelFilters(etSearch.text.toString())
            }
        }

        btnModeRadio.setOnClickListener {
            if (!isRadioMode) {
                isRadioMode = true
                updateModeButtons()
                applyChannelFilters(etSearch.text.toString())
                if (radioChannels.isEmpty()) connectAndFetchChannels(currentPort)
            }
        }

        btnRefreshSync.setOnClickListener {
            tvChannels.clear()
            radioChannels.clear()
            connectAndFetchChannels(currentPort)
        }

        btnSelectSatFilter.setOnClickListener {
            val options = mutableListOf("Toutes les chaînes (All)")
            options.addAll(discoveredSatellites)
            AlertDialog.Builder(this)
                .setTitle("Sélectionner un Satellite (${discoveredSatellites.size})")
                .setItems(options.toTypedArray()) { _, which ->
                    selectedSatFilter = if (which == 0) "ALL" else options[which]
                    btnSelectSatFilter.text = if (which == 0) "Toutes les chaînes ▾" else "$selectedSatFilter ▾"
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


        connectAndFetchChannels(currentPort)
    }

    private fun bindRemoteKey(buttonId: Int, keyCode: Int) {
        findViewById<Button>(buttonId)?.setOnClickListener {
            scope.launch { sendRawXml("{\"request\":\"1040\",\"array\":[{\"KeyValue\":\"$keyCode\"}]}") }
        }
    }

        override fun onResume() {
        super.onResume()
        scope.launch { ensureSocketConnected() }
    }

    private fun updateModeButtons() {
        btnModeTv.setBackgroundColor(if (!isRadioMode) 0xFF0284C7.toInt() else 0xFF1E293B.toInt())
        btnModeTv.setTextColor(if (!isRadioMode) 0xFFFFFFFF.toInt() else 0xFF94A3B8.toInt())
        btnModeRadio.setBackgroundColor(if (isRadioMode) 0xFFD97706.toInt() else 0xFF1E293B.toInt())
        btnModeRadio.setTextColor(if (isRadioMode) 0xFFFFFFFF.toInt() else 0xFF94A3B8.toInt())
    }

    private fun updateCleanCounter() {
        tvTitle.text = cachedDeviceName
        tvStatus.text = "${tvChannels.size} TV • ${radioChannels.size} Radio • ${discoveredSatellites.size} Sats"
    }

    private fun applyChannelFilters(query: String) {
        val q = query.lowercase().trim()
        val sourceList = if (isRadioMode) radioChannels else tvChannels
        filteredChannels.clear()
        filteredChannels.addAll(sourceList.filter { ch ->
            val matchesSat = if (isRadioMode || selectedSatFilter == "ALL") true else ch.satName == selectedSatFilter
            val matchesText = q.isEmpty() || ch.rawIdent.lowercase().contains(q) || ch.satName.lowercase().contains(q)
            matchesSat && matchesText
        })
        adapter.notifyDataSetChanged()
        updateCleanCounter()
    }

    private fun ensureSocketConnected(): Boolean {
        synchronized(socketLock) {
            try {
                if (tcpSocket != null && tcpSocket!!.isConnected && !tcpSocket!!.isClosed) return true
            } catch (_: Exception) {}
            return try {
                tcpSocket?.close()
                val s = Socket()
                s.connect(InetSocketAddress(currentIp, currentPort), 4000)
                s.soTimeout = 4500
                tcpSocket = s
                outputStream = s.getOutputStream()
                inputStream = s.getInputStream()
                outputStream!!.write(wrapGmScreenPacket("{\"request\":\"998\",\"ClientType\":\"0\",\"MobileType\":\"Android\",\"AppVersion\":\"1.0\"}"))
                outputStream!!.flush()
                Thread.sleep(250)
                drainSocketBuffer(inputStream!!)
                true
            } catch (_: Exception) {
                tcpSocket = null; outputStream = null; inputStream = null; false
            }
        }
    }

    private fun connectAndFetchChannels(port: Int) {
        currentPort = port
        scope.launch {
            if (!ensureSocketConnected()) {
                withContext(Dispatchers.Main) { updateCleanCounter() }
                return@launch
            }
            try {
                val out = outputStream ?: return@launch
                val inStr = inputStream ?: return@launch

                drainSocketBuffer(inStr)
                out.write(wrapGmScreenPacket("{\"request\":\"15\"}")); out.flush()
                delay(200)
                val handshakeReply = readGmScreenResponse(inStr)
                val deviceName = Regex("\"(?:ProductName|ModelName|STBName|DeviceName)\"\\s*:\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
                    .find(handshakeReply)?.groupValues?.get(1)
                if (!deviceName.isNullOrEmpty()) {
                    cachedDeviceName = deviceName
                    withContext(Dispatchers.Main) { tvTitle.text = cachedDeviceName }
                }

                if (tvChannels.isNotEmpty() && discoveredSatellites.isNotEmpty() && radioChannels.isNotEmpty()) {
                    withContext(Dispatchers.Main) { updateCleanCounter() }
                    return@launch
                }

                val satMap = linkedMapOf<String, String>()
                val uniqueSatList = mutableListOf<String>()
                var satReply = ""
                for (satCmd in listOf("{\"request\":\"22\",\"FromIndex\":0,\"ToIndex\":250}", "{\"request\":\"2\"}", "{\"request\":\"4\"}")) {
                    drainSocketBuffer(inStr)
                    out.write(wrapGmScreenPacket(satCmd)); out.flush(); delay(500)
                    val r = readGmScreenResponse(inStr)
                    if (r.contains("SatName", ignoreCase = true)) { satReply = r; break }
                }
                drainSocketBuffer(inStr)

                try {
                    val startArr = satReply.indexOf('['); val endArr = satReply.lastIndexOf(']')
                    if (startArr != -1 && endArr > startArr) {
                        val jsonArr = org.json.JSONArray(satReply.substring(startArr, endArr + 1))
                        for (i in 0 until jsonArr.length()) {
                            val obj = jsonArr.getJSONObject(i)
                            val rawIdx = obj.optString("SatIndex", obj.optString("SatId", i.toString())).trim()
                            val cleanIdx = (rawIdx.toIntOrNull() ?: i).toString()
                            val sName = obj.optString("SatName", "").trim()
                            val sAngle = obj.optString("SatAngle", obj.optString("Angle", "")).trim()
                            if (sName.isNotEmpty() && !satMap.containsKey(cleanIdx)) {
                                val angleVal = sAngle.toIntOrNull()
                                val angleStr = if (angleVal != null && angleVal != 0) " (${Math.abs(angleVal) / 10.0}${if (angleVal > 0) "E" else "W"})" else ""
                                var display = "$sName$angleStr"
                                if (uniqueSatList.contains(display)) display = "$display #$cleanIdx"
                                satMap[cleanIdx] = display; satMap[rawIdx] = display; uniqueSatList.add(display)
                            }
                        }
                    }
                } catch (_: Exception) {}

                if (uniqueSatList.isNotEmpty()) {
                    discoveredSatellites.clear(); discoveredSatellites.addAll(uniqueSatList)
                }

                                suspend fun fetchState(tvStateVal: Int): List<DvbChannel> {
                    val list = mutableListOf<DvbChannel>()
                    var fromIndex = 0; val step = 500; var hasMore = true
                    while (hasMore && fromIndex < 6000) {
                        drainSocketBuffer(inStr)
                        out.write(wrapGmScreenPacket("{\"request\":\"0\",\"TvState\":$tvStateVal,\"FromIndex\":$fromIndex,\"ToIndex\":${fromIndex + step - 1}}"))
                        out.flush(); delay(450)
                        val chReply = readGmScreenResponse(inStr)
                        if (chReply.isEmpty()) break
                        val batch = parseGmScreenChannels(chReply, list.size, satMap, filterRadioOnly = (tvStateVal == 1))
                        if (batch.isEmpty()) hasMore = false else {
                            list.addAll(batch)
                            if (batch.size < step) hasMore = false else fromIndex += step
                        }
                    }
                    return list
                }

                val fetchedTv = fetchState(0)
                tvChannels.clear()
                tvChannels.addAll(fetchedTv)

                val fetchedRadio = fetchState(1)
                radioChannels.clear()
                radioChannels.addAll(fetchedRadio)

                saveCachedData()
                withContext(Dispatchers.Main) { applyChannelFilters(etSearch.text.toString()) }
            } catch (_: Exception) {
                withContext(Dispatchers.Main) { updateCleanCounter() }
            }
        }
    }

    private fun parseGmScreenChannels(
        data: String,
        startOffset: Int,
        satMap: Map<String, String>,
        filterRadioOnly: Boolean = false
    ): List<DvbChannel> {
        val list = mutableListOf<DvbChannel>()
        var idx = startOffset + 1
        try {
            val startArr = data.indexOf('['); val endArr = data.lastIndexOf(']')
            if (startArr != -1 && endArr > startArr) {
                val jsonArr = org.json.JSONArray(data.substring(startArr, endArr + 1))
                for (i in 0 until jsonArr.length()) {
                    val obj = jsonArr.getJSONObject(i)
                    val name = obj.optString("ServiceName", obj.optString("ProgramName", "")).trim()
                    if (name.isEmpty()) continue

                    val vPid = obj.optString("VideoPid", obj.optString("VPid", "")).trim()
                    val aPid = obj.optString("AudioPid", obj.optString("APid", "")).trim()
                    val tvStateField = obj.optString("TvState", obj.optString("Radio", obj.optString("IsRadio", ""))).trim()
                    val srvType = obj.optString("ServiceType", "").trim()

                    val isChannelRadio = (tvStateField == "1" || srvType == "2" ||
                        (vPid.isNotEmpty() && (vPid == "0" || vPid == "8191") && aPid.isNotEmpty() && aPid != "0"))

                    if (filterRadioOnly && !isChannelRadio) continue
                    if (!filterRadioOnly && isChannelRadio) continue

                    val progId = obj.optString("ProgramId", obj.optString("ServiceID", "$idx")).trim()
                    val isScrambled = obj.optString("Scramble", "0") == "1" || obj.optInt("Scramble", 0) == 1
                    var satIdxStr = obj.optString("SatIndex", "").trim()
                    if (satIdxStr.isEmpty() && progId.length >= 4) satIdxStr = progId.substring(0, 4)
                    val satIdxClean = (satIdxStr.toIntOrNull() ?: 0).toString()
                    val satName = satMap[satIdxClean] ?: satMap[satIdxStr] ?: "Satellite $satIdxClean"

                    val freq = obj.optString("Freq", obj.optString("TpFreq", "")).trim()
                    val pol = obj.optString("Pol", obj.optString("Polar", "")).trim()
                    val sr = obj.optString("SymRate", obj.optString("SymbolRate", "")).trim()

                    val sysRaw = obj.optString("DvbSystem", obj.optString("System", obj.optString("ModulationSystem", ""))).trim().uppercase(Locale.US)
                    val modRaw = obj.optString("Modulation", obj.optString("ModType", "")).trim().uppercase(Locale.US)
                    val realSystem = when {
                        sysRaw.contains("S2X") || modRaw.contains("16APSK") || modRaw.contains("32APSK") -> "DVB-S2X"
                        sysRaw == "1" || sysRaw.contains("S2") || modRaw.contains("8PSK") -> "DVB-S2"
                        sysRaw == "0" || sysRaw == "DVB-S" || modRaw == "QPSK" -> "DVB-S"
                        sysRaw.contains("T2") -> "DVB-T2"
                        sysRaw.isNotEmpty() -> sysRaw
                        name.contains("HD", true) || name.contains("4K", true) -> "DVB-S2"
                        else -> "DVB-S"
                    }

                    list.add(
                        DvbChannel(
                            index = idx++,
                            rawIdent = name,
                            provider = satName,
                            serviceId = progId,
                            satName = satName,
                            freq = freq,
                            pol = pol,
                            symRate = sr,
                            dvbSystem = realSystem,
                            modulation = modRaw.ifEmpty { if (realSystem == "DVB-S") "QPSK" else "8PSK" },
                            fec = obj.optString("Fec", "3/4"),
                            isScrambled = isScrambled,
                            isHd = name.contains("HD", true),
                            vPid = vPid.ifEmpty { "0" },
                            aPid = aPid.ifEmpty { "0" }
                        )
                    )
                }
            }
        } catch (_: Exception) {}
        return list
    }

    private fun saveCachedData() {
        try {
            val prefs = getSharedPreferences("dg_stb_cache_$currentIp", Context.MODE_PRIVATE)
            fun toJson(list: List<DvbChannel>): String {
                val arr = org.json.JSONArray()
                for (ch in list) {
                    arr.put(JSONObject().apply {
                        put("i", ch.index); put("n", ch.rawIdent); put("id", ch.serviceId); put("s", ch.satName)
                        put("f", ch.freq); put("p", ch.pol); put("sr", ch.symRate); put("sys", ch.dvbSystem)
                        put("sc", ch.isScrambled); put("vp", ch.vPid); put("ap", ch.aPid)
                    })
                }
                return arr.toString()
            }
            prefs.edit()
                .putString("device_name", cachedDeviceName)
                .putString("sats", org.json.JSONArray(discoveredSatellites).toString())
                .putString("tv", toJson(tvChannels))
                .putString("radio", toJson(radioChannels))
                .apply()
        } catch (_: Exception) {}
    }

    private fun loadCachedData() {
        try {
            val prefs = getSharedPreferences("dg_stb_cache_$currentIp", Context.MODE_PRIVATE)
            cachedDeviceName = prefs.getString("device_name", "GN-2500HD HYBRID") ?: "GN-2500HD HYBRID"
            val satsStr = prefs.getString("sats", "") ?: ""
            if (satsStr.isNotEmpty()) {
                val arr = org.json.JSONArray(satsStr)
                discoveredSatellites.clear()
                for (i in 0 until arr.length()) discoveredSatellites.add(arr.getString(i))
            }
            fun fromJson(jsonStr: String, target: MutableList<DvbChannel>) {
                if (jsonStr.isEmpty()) return
                val arr = org.json.JSONArray(jsonStr)
                target.clear()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i); val name = o.optString("n")
                    val sys = o.optString("sys", if (name.contains("HD", true)) "DVB-S2" else "DVB-S")
                    target.add(DvbChannel(o.optInt("i", i + 1), name, o.optString("s"), o.optString("id"), o.optString("s"), o.optString("f"), o.optString("p"), o.optString("sr"), sys, if (sys == "DVB-S") "QPSK" else "8PSK", "3/4", o.optBoolean("sc", false), name.contains("HD", true), o.optString("vp", "0"), o.optString("ap", "0")))
                }
            }
            fromJson(prefs.getString("tv", "") ?: "", tvChannels)
            fromJson(prefs.getString("radio", "") ?: "", radioChannels)
        } catch (_: Exception) {}
    }

    private fun wrapGmScreenPacket(payloadStr: String): ByteArray {
        val payloadBytes = payloadStr.toByteArray(Charsets.UTF_8)
        val header = String.format(Locale.US, "Start%07dEnd", payloadBytes.size).toByteArray(Charsets.US_ASCII)
        return header + payloadBytes
    }

    private fun drainSocketBuffer(inStr: InputStream) {
        try { val dump = ByteArray(8192); while (inStr.available() > 0) { inStr.read(dump); Thread.sleep(20) } } catch (_: Exception) {}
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
                    if (System.currentTimeMillis() - lastReadTime > 1200) break
                    Thread.sleep(40); idleAttempts++
                }
            } catch (_: Exception) { break }
        }
        val raw = allBytes.toByteArray(); if (raw.isEmpty()) return ""
        val searchStart = if (headerEndOffset > 0) headerEndOffset else 0
        for (i in searchStart until raw.size - 1) {
            if ((raw[i].toInt() and 0xFF) == 0x78 && ((raw[i + 1].toInt() and 0xFF) in listOf(0x01, 0x9C, 0xDA))) {
                try {
                    val inflater = java.util.zip.Inflater()
                    inflater.setInput(raw, i, raw.size - i)
                    val outBuf = ByteArray(32768); val resOut = java.io.ByteArrayOutputStream()
                    while (!inflater.finished()) { val count = inflater.inflate(outBuf); if (count == 0) break; resOut.write(outBuf, 0, count) }
                    inflater.end()
                    val decoded = resOut.toString("UTF-8")
                    if (decoded.isNotEmpty()) return decoded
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
                        pbSatSignal.progress = strength; pbSatQuality.progress = quality
                        tvSatStrengthVal.text = "$strength%"; tvSatQualityVal.text = "$quality%"; tvSatFinderDb.text = dbStr
                        tvSatFinderDb.setTextColor(when { quality >= 65 -> 0xFF22C55E.toInt(); quality >= 40 -> 0xFFEAB308.toInt(); else -> 0xFFEF4444.toInt() })
                    }
                } catch (_: Throwable) {}
                delay(1000)
            }
        }
    }

    private fun sendRawXml(cmd: String) {
        if (!ensureSocketConnected()) return
        try {
            outputStream?.write(wrapGmScreenPacket(cmd)); outputStream?.flush()
        } catch (_: Throwable) {
            try { tcpSocket?.close() } catch (_: Throwable) {}
            tcpSocket = null
            if (ensureSocketConnected()) {
                try { outputStream?.write(wrapGmScreenPacket(cmd)); outputStream?.flush() } catch (_: Throwable) {}
            }
        }
    }

    private fun showPlayerDialog(ch: DvbChannel) {
        val options = arrayOf("📺 Switch Channel on TV (STB)", "📱 Watch Stream on Phone", "ℹ️ Channel Info")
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

    private fun switchChannelOnStb(ch: DvbChannel) {
        scope.launch {
            val tvStateVal = if (isRadioMode) 1 else 0
            val progIndex = ch.index - 1
            sendRawXml("{\"request\":\"101\",\"TvState\":$tvStateVal,\"array\":[{\"ProgramId\":\"${ch.serviceId}\",\"ProgramIndex\":$progIndex}]}")
            delay(150)
            for (d in ch.index.toString()) {
                sendRawXml("{\"request\":\"1040\",\"array\":[{\"KeyValue\":\"${12 + (d - '0')}\"}]}")
                delay(100)
            }
            sendRawXml("{\"request\":\"1040\",\"array\":[{\"KeyValue\":\"5\"}]}")
            withContext(Dispatchers.Main) { adapter.activeProgramId = ch.serviceId; adapter.notifyDataSetChanged() }
        }
    }

    private fun streamChannelToPhone(ch: DvbChannel) {
        scope.launch {
            var directUrl = ""
            var rawReply = ""
            if (ensureSocketConnected()) {
                try {
                    val tvStateStr = if (isRadioMode) "1" else "0"
                    val tvStateVal = if (isRadioMode) 1 else 0
                    val progIndex = ch.index - 1
                    val out = outputStream!!; val inStr = inputStream!!
                    drainSocketBuffer(inStr)
                    out.write(wrapGmScreenPacket("{\"request\":\"101\",\"TvState\":$tvStateVal,\"array\":[{\"ProgramId\":\"${ch.serviceId}\",\"ProgramIndex\":$progIndex}]}"))
                    out.flush(); delay(350); drainSocketBuffer(inStr)

                    out.write(wrapGmScreenPacket("{\"ProgramId\":\"${ch.serviceId}\",\"request\":\"104\"}"))
                    out.flush(); delay(200)
                    val r104 = readGmScreenResponse(inStr).replace("\\/", "/")

                    out.write(wrapGmScreenPacket("{\"array\":[{\"ProgramId\":\"${ch.serviceId}\",\"TvState\":\"$tvStateStr\"}],\"request\":\"1009\"}"))
                    out.flush(); delay(250)
                    val r1009 = readGmScreenResponse(inStr).replace("\\/", "/")
                    rawReply = "$r104 $r1009".trim()
                    directUrl = Regex("((?:http|rtsp)://[^\"\\s,}\\]]+)", RegexOption.IGNORE_CASE).find(rawReply)?.groupValues?.get(1) ?: ""
                } catch (_: Exception) {}
            }
            val streamUrl = directUrl.ifEmpty { "rtsp://$currentIp:554/" }
            withContext(Dispatchers.Main) {
                adapter.activeProgramId = ch.serviceId
                adapter.notifyDataSetChanged()
                startActivity(Intent(this@ChannelsActivity, PlayerActivity::class.java).apply {
                    putExtra("CHANNEL_NAME", "${String.format(Locale.US, "%04d", ch.index)} • ${ch.rawIdent}")
                    putExtra("STREAM_URL", streamUrl)
                    putExtra("RAW_REPLY", rawReply)
                    putExtra("STB_IP", currentIp)
                    putExtra("PROGRAM_ID", ch.serviceId)
                })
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
        AlertDialog.Builder(this).setTitle("Channel Details").setMessage(info).setPositiveButton("OK", null).show()
    }

    private fun updateStatus(msg: String) {
        runOnUiThread { tvStatus.text = msg }
    }

    override fun onDestroy() {
        super.onDestroy()
        monitorJob?.cancel()
        scope.cancel()
        try { tcpSocket?.close() } catch (_: Throwable) {}
        try { toneGenerator?.release() } catch (_: Throwable) {}
    }
}


                                
