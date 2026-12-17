package com.example.signal

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.wifi.WifiManager
import android.os.Bundle
import android.telephony.CellInfoLte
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
    private val lteEntries = ArrayList<Entry>()
    private var timeSec = 0f
    private val scope = CoroutineScope(Dispatchers.Main + Job())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Создаём простой интерфейс программно (без XML-разметки)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
        }
        infoText = TextView(this).apply { textSize = 16f }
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

        // Запрос разрешений (обязательно для Android без root)
        val permissions = arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.READ_PHONE_STATE
        )
        ActivityCompat.requestPermissions(this, permissions, 1)

        startMonitoring()
    }

    private fun startMonitoring() {
        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val telephonyManager = getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager

        scope.launch {
            while (isActive) {
                if (ActivityCompat.checkSelfPermission(this@MainActivity, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                    
                    // 1. Получаем Wi-Fi (в dBm)
                    val wifiRssi = wifiManager.connectionInfo.rssi
                    val wifiFreq = wifiManager.connectionInfo.frequency // 2400 или 5000 МГц

                    // 2. Получаем LTE (в dBm)
                    val cellInfos = telephonyManager.allCellInfo
                    val lteInfo = cellInfos?.filterIsInstance<CellInfoLte>()?.firstOrNull { it.isRegistered }
                    val lteRsrp = lteInfo?.cellSignalStrength?.rsrp ?: -140

                    infoText.text = "Wi-Fi: $wifiRssi dBm ($wifiFreq MHz)  |  LTE: $lteRsrp dBm"

                    // Добавляем точки на график (фильтруем некорректные значения)
                    if (wifiRssi > -127) wifiEntries.add(Entry(timeSec, wifiRssi.toFloat()))
                    if (lteRsrp > -140) lteEntries.add(Entry(timeSec, lteRsrp.toFloat()))

                    updateChart()
                    timeSec += 1f
                } else {
                    infoText.text = "Выдайте разрешение на геолокацию и телефон!"
                }
                delay(1000) // Опрос раз в секунду
            }
        }
    }

    private fun updateChart() {
        val wifiSet = LineDataSet(wifiEntries, "Wi-Fi (dBm)").apply {
            color = Color.BLUE
            setDrawCircles(false)
            lineWidth = 2f
        }
        val lteSet = LineDataSet(lteEntries, "LTE (dBm)").apply {
            color = Color.RED
            setDrawCircles(false)
            lineWidth = 2f
        }
        chart.data = LineData(wifiSet, lteSet)
        chart.notifyDataSetChanged()
        chart.invalidate()
    }

    override fun onDestroy() {
        super.onDestroy()
        scope.cancel()
    }
}
