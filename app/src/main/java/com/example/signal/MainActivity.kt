package com.example.signal

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.telephony.*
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
    val cid: String = "-"
)

class MainActivity : AppCompatActivity() {

    private lateinit var chart: LineChart
    private lateinit var infoText: TextView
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
        chart = LineChart(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            description.text = "Сигнал (dBm): ближе к 0 — лучше"
        }
        layout.addView(infoText)
        layout.addView(chart)
        setContentView(layout)

        val permissions = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.READ_PHONE_STATE
        )
        ActivityCompat.requestPermissions(this, permissions, 1)

        startMonitoring()
    }

    private fun startMonitoring() {
        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val baseTelephony = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
        val subscriptionManager = getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager

        scope.launch {
            while (isActive) {
                val hasLoc = ActivityCompat.checkSelfPermission(this@MainActivity, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                val hasPhone = ActivityCompat.checkSelfPermission(this@MainActivity, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

                if (hasLoc && hasPhone) {
                    val wifiRssi = wifiManager.connectionInfo.rssi
                    val wifiFreq = wifiManager.connectionInfo.frequency

                    val subs = subscriptionManager.activeSubscriptionInfoList?.sortedBy { it.simSlotIndex } ?: emptyList()

                    var sim1Line = "SIM1: нет"
                    var sim2Line = "SIM2: нет"

                    if (subs.isNotEmpty()) {
                        val sub1 = subs[0]
                        val d1 = getCellDetails(baseTelephony.createForSubscriptionId(sub1.subscriptionId))
                        sim1Line = "SIM1 (${sub1.carrierName}): ${d1.dbm} dBm | ${d1.type} | Band: ${d1.band} | CID: ${d1.cid}"
                        if (d1.dbm > -140) sim1Entries.add(Entry(timeSec, d1.dbm.toFloat()))
                    }

                    if (subs.size > 1) {
                        val sub2 = subs[1]
                        val d2 = getCellDetails(baseTelephony.createForSubscriptionId(sub2.subscriptionId))
                        sim2Line = "SIM2 (${sub2.carrierName}): ${d2.dbm} dBm | ${d2.type} | Band: ${d2.band} | CID: ${d2.cid}"
                        if (d2.dbm > -140) sim2Entries.add(Entry(timeSec, d2.dbm.toFloat()))
                    }

                    infoText.text = "Wi-Fi: $wifiRssi dBm ($wifiFreq MHz)\n$sim1Line\n$sim2Line"

                    if (wifiRssi > -127) wifiEntries.add(Entry(timeSec, wifiRssi.toFloat()))

                    updateChart()
                    timeSec += 1f
                } else {
                    infoText.text = "Выдайте разрешения на геолокацию и телефон!"
                }
                delay(1000)
            }
        }
    }

    private fun getCellDetails(tm: TelephonyManager): CellDetails {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return CellDetails()
        }

        val cellInfos = tm.allCellInfo ?: emptyList()

        // 1. Проверка 5G (NR)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val nr = cellInfos.filterIsInstance<CellInfoNr>().firstOrNull { it.isRegistered }
            if (nr != null) {
                val id = nr.cellIdentity as CellIdentityNr
                val ss = nr.cellSignalStrength as CellSignalStrengthNr
                val dbm = if (ss.ssRsrp != CellInfo.UNAVAILABLE) ss.ssRsrp else -140
                val cid = if (id.nci != CellInfo.UNAVAILABLE_LONG) id.nci.toString() else "-"
                val band = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && id.bands.isNotEmpty()) {
                    "n" + id.bands.joinToString(",")
                } else {
                    earfcnToNrBand(id.nrarfcn)
                }
                return CellDetails(dbm, "5G NR", band, cid)
            }
        }

        // 2. Проверка 4G (LTE)
        val lte = cellInfos.filterIsInstance<CellInfoLte>().firstOrNull { it.isRegistered }
        if (lte != null) {
            val id = lte.cellIdentity
            val dbm = lte.cellSignalStrength.rsrp
            val cid = if (id.ci != CellInfo.UNAVAILABLE) id.ci.toString() else "-"
            val band = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && id.bands.isNotEmpty()) {
                "B" + id.bands.joinToString(",")
            } else {
                earfcnToLteBand(id.earfcn)
            }
            return CellDetails(dbm, "LTE", band, cid)
        }

        // 3. Проверка 3G (WCDMA)
        val wcdma = cellInfos.filterIsInstance<CellInfoWcdma>().firstOrNull { it.isRegistered }
        if (wcdma != null) {
            val id = wcdma.cellIdentity
            val dbm = wcdma.cellSignalStrength.dbm
            val cid = if (id.cid != CellInfo.UNAVAILABLE) id.cid.toString() else "-"
            return CellDetails(dbm, "3G", "UARFCN:${id.uarfcn}", cid)
        }

        // 4. Проверка 2G (GSM)
        val gsm = cellInfos.filterIsInstance<CellInfoGsm>().firstOrNull { it.isRegistered }
        if (gsm != null) {
            val id = gsm.cellIdentity
            val dbm = gsm.cellSignalStrength.dbm
            val cid = if (id.cid != CellInfo.UNAVAILABLE) id.cid.toString() else "-"
            return CellDetails(dbm, "2G", "ARFCN:${id.arfcn}", cid)
        }

        // Резерв, если модем скрывает детали соты для второй SIM, но отдаёт уровень сигнала
        val fallbackDbm = tm.signalStrength?.cellSignalStrengths?.firstOrNull()?.dbm ?: -140
        return CellDetails(if (fallbackDbm < 0) fallbackDbm else -140, "Cell", "-", "-")
    }

    // Расчёт популярных европейских/СНГ LTE Band по EARFCN
    private fun earfcnToLteBand(earfcn: Int): String {
        return when (earfcn) {
            in 0..599 -> "B1 (2100)"
            in 1200..1949 -> "B3 (1800)"
            in 2750..3449 -> "B7 (2600)"
            in 3450..3799 -> "B8 (900)"
            in 6150..6449 -> "B20 (800)"
            in 9210..9659 -> "B28 (700)"
            in 37750..38249 -> "B38 (2600 TDD)"
            in 38650..39649 -> "B40 (2300 TDD)"
            else -> if (earfcn > 0) "EARFCN:$earfcn" else "-"
        }
    }

    // Расчёт популярных 5G Band по NR-ARFCN
    private fun earfcnToNrBand(nrarfcn: Int): String {
        return when (nrarfcn) {
            in 422000..434000 -> "n1"
            in 361000..376000 -> "n3"
            in 524000..538000 -> "n7"
            in 151600..160600 -> "n28"
            in 620000..653333 -> "n78 (3500)"
            else -> if (nrarfcn > 0) "NR:$nrarfcn" else "-"
        }
    }

    private fun updateChart() {
        val sets = ArrayList<LineDataSet>()

        if (wifiEntries.isNotEmpty()) {
            sets.add(LineDataSet(wifiEntries, "Wi-Fi").apply {
                color = Color.BLUE
                setDrawCircles(false)
                lineWidth = 2f
            })
        }
        if (sim1Entries.isNotEmpty()) {
            sets.add(LineDataSet(sim1Entries, "SIM 1").apply {
                color = Color.RED
                setDrawCircles(false)
                lineWidth = 2f
            })
        }
        if (sim2Entries.isNotEmpty()) {
            sets.add(LineDataSet(sim2Entries, "SIM 2").apply {
                color = Color.GREEN
                setDrawCircles(false)
                lineWidth = 2f
            })
        }

        if (sets.isNotEmpty()) {
            chart.data = LineData(sets.toList())
            chart.notifyDataSetChanged()
            chart.invalidate()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }
}
