package com.example.signal

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.wifi.WifiManager
import android.os.Bundle
import android.telephony.CellInfoLte
import android.telephony.CellInfoNr
import android.telephony.CellSignalStrengthNr
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.github.mikephil.charting.charts.LineChart
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet
import kotlinx.coroutines.*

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
            setPadding(32, 32, 32, 32)
        }
        infoText = TextView(this).apply { textSize = 14f }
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
                    // 1. Wi-Fi
                    val wifiRssi = wifiManager.connectionInfo.rssi
                    val wifiFreq = wifiManager.connectionInfo.frequency

                    // 2. Получаем список активных SIM-карт, отсортированный по слотам (0 и 1)
                    val subs = subscriptionManager.activeSubscriptionInfoList?.sortedBy { it.simSlotIndex } ?: emptyList()

                    var sim1Text = "SIM1: нет"
                    var sim2Text = "SIM2: нет"

                    if (subs.isNotEmpty()) {
                        val sub1 = subs[0]
                        val rsrp1 = getSignalDbm(baseTelephony.createForSubscriptionId(sub1.subscriptionId))
                        sim1Text = "SIM1 (${sub1.carrierName}): $rsrp1 dBm"
                        if (rsrp1 > -140) sim1Entries.add(Entry(timeSec, rsrp1.toFloat()))
                    }

                    if (subs.size > 1) {
                        val sub2 = subs[1]
                        val rsrp2 = getSignalDbm(baseTelephony.createForSubscriptionId(sub2.subscriptionId))
                        sim2Text = "SIM2 (${sub2.carrierName}): $rsrp2 dBm"
                        if (rsrp2 > -140) sim2Entries.add(Entry(timeSec, rsrp2.toFloat()))
                    }

                    infoText.text = "Wi-Fi: $wifiRssi dBm ($wifiFreq MHz)\n$sim1Text  |  $sim2Text"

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

    // Извлекаем уровень сигнала для LTE или 5G (NR)
    private fun getSignalDbm(tm: TelephonyManager): Int {
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return -140
        
        // Сначала пробуем современный API signalStrength (работает для обеих SIM без root)
        val signalStrength = tm.signalStrength
        val cellStrengths = signalStrength?.cellSignalStrengths
        if (!cellStrengths.isNullOrEmpty()) {
            val dbm = cellStrengths.first().dbm
            if (dbm != Int.MAX_VALUE && dbm < 0) return dbm
        }

        // Резервный способ через allCellInfo
        val cellInfos = tm.allCellInfo ?: return -140
        val lte = cellInfos.filterIsInstance<CellInfoLte>().firstOrNull { it.isRegistered }
        if (lte != null) return lte.cellSignalStrength.rsrp

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val nr = cellInfos.filterIsInstance<CellInfoNr>().firstOrNull { it.isRegistered }
            if (nr != null) return (nr.cellSignalStrength as CellSignalStrengthNr).ssRsrp
        }

        return -140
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
