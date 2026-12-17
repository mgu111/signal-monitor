package com.example.signal

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.telephony.*
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.github.mikephil.charting.charts.LineChart
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet
import kotlinx.coroutines.*

data class CellDetails(
    val dbm: Int = -140,
    val type: String = "N/A",
    val band: String = "-",
    val cellIdInfo: String = "-"
)

class MainActivity : AppCompatActivity() {

    private lateinit var chart: LineChart
    private lateinit var infoText: TextView
    private lateinit var cbWifi: CheckBox
    private lateinit var cbSim1: CheckBox
    private lateinit var cbSim2: CheckBox

    private val wifiEntries = ArrayList<Entry>()
    private val sim1Entries = ArrayList<Entry>()
    private val sim2Entries = ArrayList<Entry>()
    private var timeSec = 0f
    private val scope = CoroutineScope(Dispatchers.Main + Job())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
        }

        infoText = TextView(this).apply { textSize = 13f }

        // Панель управления: чекбоксы линий и кнопка сброса
        val controlsLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8, 0, 8)
        }

        cbWifi = CheckBox(this).apply {
            text = "Wi-Fi"
            setTextColor(Color.BLUE)
            isChecked = true
            setOnCheckedChangeListener { _, _ -> updateChart() }
        }
        cbSim1 = CheckBox(this).apply {
            text = "SIM 1"
            setTextColor(Color.RED)
            isChecked = true
            setOnCheckedChangeListener { _, _ -> updateChart() }
        }
        cbSim2 = CheckBox(this).apply {
            text = "SIM 2"
            setTextColor(Color.parseColor("#008000"))
            isChecked = true
            setOnCheckedChangeListener { _, _ -> updateChart() }
        }
        val btnClear = Button(this).apply {
            text = "Сброс"
            setOnClickListener {
                wifiEntries.clear()
                sim1Entries.clear()
                sim2Entries.clear()
                timeSec = 0f
                chart.clear()
                chart.invalidate()
            }
        }

        controlsLayout.addView(cbWifi)
        controlsLayout.addView(cbSim1)
        controlsLayout.addView(cbSim2)
        controlsLayout.addView(btnClear)

        chart = LineChart(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            description.text = "Сигнал (dBm): ближе к 0 — лучше"
        }

        layout.addView(infoText)
        layout.addView(controlsLayout)
        layout.addView(chart)
        setContentView(layout)

        val permissions = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.READ_PHONE_STATE
        )
        ActivityCompat.requestPermissions(this, permissions, 1)

        startMonitoring()
    }

    private fun isLocationEnabled(): Boolean {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lm.isLocationEnabled
        } else {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }

    private fun startMonitoring() {
        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val baseTelephony = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        val subscriptionManager = getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager

        scope.launch {
            while (isActive) {
                val hasPhone = ActivityCompat.checkSelfPermission(this@MainActivity, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
                val hasLocPerm = ActivityCompat.checkSelfPermission(this@MainActivity, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                val locOn = isLocationEnabled()

                if (hasPhone) {
                    val wifiRssi = wifiManager.connectionInfo.rssi
                    val wifiFreq = wifiManager.connectionInfo.frequency

                    val subs = subscriptionManager.activeSubscriptionInfoList?.sortedBy { it.simSlotIndex } ?: emptyList()

                    var sim1Line = "SIM1: нет"
                    var sim2Line = "SIM2: нет"

                    if (subs.isNotEmpty()) {
                        val sub1 = subs[0]
                        val d1 = getCellDetails(baseTelephony.createForSubscriptionId(sub1.subscriptionId), sub1, 0, hasLocPerm && locOn)
                        sim1Line = "SIM1 (${sub1.carrierName}): ${d1.dbm} dBm | ${d1.type} | ${d1.band} | ${d1.cellIdInfo}"
                        if (d1.dbm > -140) sim1Entries.add(Entry(timeSec, d1.dbm.toFloat()))
                    }

                    if (subs.size > 1) {
                        val sub2 = subs[1]
                        val d2 = getCellDetails(baseTelephony.createForSubscriptionId(sub2.subscriptionId), sub2, 1, hasLocPerm && locOn)
                        sim2Line = "SIM2 (${sub2.carrierName}): ${d2.dbm} dBm | ${d2.type} | ${d2.band} | ${d2.cellIdInfo}"
                        if (d2.dbm > -140) sim2Entries.add(Entry(timeSec, d2.dbm.toFloat()))
                    }

                    infoText.text = "Wi-Fi: $wifiRssi dBm ($wifiFreq MHz)\n$sim1Line\n$sim2Line"

                    if (wifiRssi > -127) wifiEntries.add(Entry(timeSec, wifiRssi.toFloat()))

                    updateChart()
                    timeSec += 1f
                } else {
                    infoText.text = "Выдайте разрешение на доступ к телефону!"
                }
                delay(1000)
            }
        }
    }

    private fun getCellDetails(tm: TelephonyManager, sub: SubscriptionInfo, slotIdx: Int, canReadCellIdentity: Boolean): CellDetails {
        val isolatedDbm = tm.signalStrength?.cellSignalStrengths?.firstOrNull()?.dbm?.takeIf { it < 0 }
        val netType = if (ActivityCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
            networkTypeToString(tm.dataNetworkType)
        } else {
            "Cell"
        }

        if (!canReadCellIdentity) {
            return CellDetails(isolatedDbm ?: -140, netType, "-", "-")
        }

        val registeredCells = try {
            tm.allCellInfo?.filter { it.isRegistered } ?: emptyList()
        } catch (e: SecurityException) {
            emptyList()
        }

        val targetMcc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) sub.mccString else sub.mcc.toString()
        val targetMnc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) sub.mncString else sub.mnc.toString()

        val matchingCells = registeredCells.filter { cell ->
            val (mcc, mnc) = getCellMccMnc(cell)
            mcc == targetMcc && (mnc == targetMnc || mnc?.trimStart('0') == targetMnc?.trimStart('0'))
        }

        val cell = if (matchingCells.size > 1 && slotIdx < matchingCells.size) {
            matchingCells[slotIdx]
        } else {
            matchingCells.firstOrNull()
        }

        if (cell != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && cell is CellInfoNr) {
                val id = cell.cellIdentity as CellIdentityNr
                val ss = cell.cellSignalStrength as CellSignalStrengthNr
                val dbm = isolatedDbm ?: if (ss.ssRsrp != CellInfo.UNAVAILABLE) ss.ssRsrp else -140
                val nci = id.nci
                val idStr = if (nci != CellInfo.UNAVAILABLE_LONG) {
                    val gnb = nci shr 14
                    val cid = nci and 0x3FFF
                    "gNB:$gnb-$cid (NCI:$nci)"
                } else "-"
                val band = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && id.bands.isNotEmpty()) {
                    id.bands.joinToString(",") { formatNrBandNumber(it) }
                } else {
                    nrarfcnToNrBand(id.nrarfcn)
                }
                return CellDetails(dbm, "5G NR", band, idStr)
            }

            if (cell is CellInfoLte) {
                val id = cell.cellIdentity
                val dbm = isolatedDbm ?: cell.cellSignalStrength.rsrp
                val eci = id.ci
                val idStr = if (eci != CellInfo.UNAVAILABLE) {
                    val enb = eci shr 8
                    val cid = eci and 0xFF
                    "eNB:$enb-$cid (CI:$eci)"
                } else "-"
                val band = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && id.bands.isNotEmpty()) {
                    id.bands.joinToString(",") { formatLteBandNumber(it) }
                } else {
                    earfcnToLteBand(id.earfcn)
                }
                return CellDetails(dbm, "LTE", band, idStr)
            }

            if (cell is CellInfoWcdma) {
                val id = cell.cellIdentity
                val dbm = isolatedDbm ?: cell.cellSignalStrength.dbm
                val uc = id.cid
                val idStr = if (uc != CellInfo.UNAVAILABLE) {
                    val rnc = uc shr 16
                    val cid = uc and 0xFFFF
                    "RNC:$rnc-$cid (CI:$uc)"
                } else "-"
                return CellDetails(dbm, "3G", uarfcnTo3gBand(id.uarfcn), idStr)
            }

            if (cell is CellInfoGsm) {
                val id = cell.cellIdentity
                val dbm = isolatedDbm ?: cell.cellSignalStrength.dbm
                val cid = if (id.cid != CellInfo.UNAVAILABLE) "CID:${id.cid}" else "-"
                return CellDetails(dbm, "2G", arfcnTo2gBand(id.arfcn), cid)
            }
        }

        return CellDetails(isolatedDbm ?: -140, netType, "-", "-")
    }

    private fun getCellMccMnc(cell: CellInfo): Pair<String?, String?> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && cell is CellInfoNr) {
            val id = cell.cellIdentity as CellIdentityNr
            return Pair(id.mccString, id.mncString)
        }
        if (cell is CellInfoLte) {
            val id = cell.cellIdentity
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Pair(id.mccString, id.mncString)
            else Pair(id.mcc.toString(), id.mnc.toString())
        }
        if (cell is CellInfoWcdma) {
            val id = cell.cellIdentity
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Pair(id.mccString, id.mncString)
            else Pair(id.mcc.toString(), id.mnc.toString())
        }
        if (cell is CellInfoGsm) {
            val id = cell.cellIdentity
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) Pair(id.mccString, id.mncString)
            else Pair(id.mcc.toString(), id.mnc.toString())
        }
        return Pair(null, null)
    }

    private fun networkTypeToString(type: Int): String {
        return when (type) {
            TelephonyManager.NETWORK_TYPE_NR -> "5G NR"
            TelephonyManager.NETWORK_TYPE_LTE -> "LTE"
            TelephonyManager.NETWORK_TYPE_HSPAP, TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_HSDPA, TelephonyManager.NETWORK_TYPE_UMTS -> "3G"
            TelephonyManager.NETWORK_TYPE_EDGE, TelephonyManager.NETWORK_TYPE_GPRS,
            TelephonyManager.NETWORK_TYPE_GSM -> "2G"
            else -> "Cell"
        }
    }

    private fun formatLteBandNumber(band: Int): String {
        return when (band) {
            1 -> "B1 (2100)"
            3 -> "B3 (1800)"
            7 -> "B7 (2600)"
            8 -> "B8 (900)"
            9 -> "B9 (1800)"
            20 -> "B20 (800)"
            28 -> "B28 (700)"
            38 -> "B38 (2600 TDD)"
            40 -> "B40 (2300 TDD)"
            else -> "B$band"
        }
    }

    private fun earfcnToLteBand(earfcn: Int): String {
        return when (earfcn) {
            in 0..599 -> "B1 (2100)"
            in 1200..1949 -> "B3 (1800)"
            in 2750..3449 -> "B7 (2600)"
            in 3450..3799 -> "B8 (900)"
            in 3800..4149 -> "B9 (1800)"
            in 6150..6449 -> "B20 (800)"
            in 9210..9659 -> "B28 (700)"
            in 37750..38249 -> "B38 (2600 TDD)"
            in 38650..39649 -> "B40 (2300 TDD)"
            else -> if (earfcn > 0) "EARFCN:$earfcn" else "-"
        }
    }

    private fun formatNrBandNumber(band: Int): String {
        return when (band) {
            1 -> "n1 (2100)"
            3 -> "n3 (1800)"
            7 -> "n7 (2600)"
            8 -> "n8 (900)"
            20 -> "n20 (800)"
            28 -> "n28 (700)"
            78 -> "n78 (3500)"
            else -> "n$band"
        }
    }

    private fun nrarfcnToNrBand(nrarfcn: Int): String {
        return when (nrarfcn) {
            in 422000..434000 -> "n1 (2100)"
            in 361000..376000 -> "n3 (1800)"
            in 524000..538000 -> "n7 (2600)"
            in 185000..192000 -> "n8 (900)"
            in 158200..164200 -> "n20 (800)"
            in 151600..160600 -> "n28 (700)"
            in 620000..653333 -> "n78 (3500)"
            else -> if (nrarfcn > 0) "NR:$nrarfcn" else "-"
        }
    }

    private fun uarfcnTo3gBand(uarfcn: Int): String {
        return when (uarfcn) {
            in 10562..10838 -> "B1 (2100)"
            in 2937..3088 -> "B8 (900)"
            else -> if (uarfcn > 0) "UARFCN:$uarfcn" else "-"
        }
    }

    private fun arfcnTo2gBand(arfcn: Int): String {
        return when (arfcn) {
            in 0..124, in 955..1023 -> "GSM-900"
            in 512..885 -> "DCS-1800"
            in 128..251 -> "GSM-850"
            else -> if (arfcn >= 0) "ARFCN:$arfcn" else "-"
        }
    }

    private fun updateChart() {
        val sets = ArrayList<LineDataSet>()

        if (cbWifi.isChecked && wifiEntries.isNotEmpty()) {
            sets.add(LineDataSet(wifiEntries, "Wi-Fi").apply {
                color = Color.BLUE
                setDrawCircles(false)
                lineWidth = 2f
            })
        }
        if (cbSim1.isChecked && sim1Entries.isNotEmpty()) {
            sets.add(LineDataSet(sim1Entries, "SIM 1").apply {
                color = Color.RED
                setDrawCircles(false)
                lineWidth = 2f
            })
        }
        if (cbSim2.isChecked && sim2Entries.isNotEmpty()) {
            sets.add(LineDataSet(sim2Entries, "SIM 2").apply {
                color = Color.parseColor("#008000")
                setDrawCircles(false)
                lineWidth = 2f
            })
        }

        if (sets.isNotEmpty()) {
            chart.data = LineData(sets.toList())
            chart.notifyDataSetChanged()
            chart.invalidate()
        } else {
            chart.clear()
            chart.invalidate()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }
}
