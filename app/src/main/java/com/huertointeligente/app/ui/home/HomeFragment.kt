package com.huertointeligente.app.ui.home

import android.content.res.ColorStateList
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.mlkit.vision.common.InputImage
import com.huertointeligente.app.R
import com.huertointeligente.app.data.model.DataSourceMode
import com.huertointeligente.app.data.model.Huerto
import com.huertointeligente.app.data.model.SensorReading
import com.huertointeligente.app.databinding.FragmentHomeBinding
import com.huertointeligente.app.databinding.ItemMetricCardBinding
import com.huertointeligente.app.domain.AdviceType
import com.huertointeligente.app.domain.Analyzer
import com.huertointeligente.app.domain.Crops
import com.huertointeligente.app.domain.Level
import com.huertointeligente.app.domain.Range
import com.huertointeligente.app.ui.MainViewModel
import com.huertointeligente.app.ui.widgets.ChartPoint
import com.huertointeligente.app.util.fmt0
import com.huertointeligente.app.util.fmt1
import com.huertointeligente.app.util.fmt2
import com.huertointeligente.app.util.levelColor
import com.huertointeligente.app.util.relativeTime
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class HomeFragment : Fragment() {

    private var _binding: FragmentHomeBinding? = null
    private val b get() = _binding!!
    private val vm: MainViewModel by activityViewModels()

    private var chartHuertoId = -1L
    private var lastChartLoad = 0L

    private val pickQrImageLauncher =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                try {
                    val image = InputImage.fromFilePath(requireContext(), uri)
                    BarcodeScanning.getClient().process(image)
                        .addOnSuccessListener { barcodes: List<Barcode> ->
                            val barcode = barcodes.firstOrNull { it.rawValue != null }
                            if (barcode != null) {
                                val scannedUrl = barcode.rawValue!!
                                vm.linkDevice(scannedUrl) { _, msg ->
                                    Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
                                }
                            } else {
                                Toast.makeText(requireContext(), "No se encontró ningún código QR válido en la imagen", Toast.LENGTH_SHORT).show()
                            }
                        }
                        .addOnFailureListener { e: Exception ->
                            Toast.makeText(requireContext(), "Error al procesar la imagen: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                } catch (_: Exception) {
                    Toast.makeText(requireContext(), "No se pudo cargar la imagen", Toast.LENGTH_SHORT).show()
                }
            }
        }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHomeBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        b.swipe.setOnRefreshListener { vm.refresh() }
        b.bannerCard.setOnClickListener { findNavController().navigate(R.id.cropsFragment) }
        b.btnHistory.setOnClickListener { findNavController().navigate(R.id.historyFragment) }
        b.btnScanQr.setOnClickListener { scanQrAndSaveHuerto() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(vm.selected, vm.reading, vm.conn) { h, r, c -> Triple(h, r, c) }
                    .collect { (h, r, c) -> render(h, r, c) }
            }
        }
    }

    private fun render(h: Huerto?, r: SensorReading?, c: MainViewModel.Conn) {
        Log.d("HuertoStartup", "HomeFragment render called")
        val ctx = context ?: return
        if (_binding == null) return
        val crop = Crops.forHuerto(h)
        b.swipe.isRefreshing = c is MainViewModel.Conn.Loading && r != null

        // Evaluación de desconexión real (> 25 segundos sin actualización o error de red en modo real)
        val now = System.currentTimeMillis()
        val isDemo = vm.prefs.mode == DataSourceMode.SIMULATED
        val hasNoDevice = !isDemo && h?.deviceUrl.isNullOrBlank()
        val isStale = r != null && (now - r.timestamp > 25_000L)
        val isOffline = !isDemo && !hasNoDevice && (isStale || c is MainViewModel.Conn.Error || r == null)

        // Encabezado de la pantalla
        val modeLabel = if (isDemo) "[Demo]" else "[Real]"
        val cropLabel = if (h?.cropId != null) getString(crop.nameRes) else getString(R.string.crop_none)
        b.tvHuertoInfo.text = if (h == null) getString(R.string.no_huerto)
        else listOf("$cropLabel $modeLabel", h.location).filter { it.isNotBlank() }.joinToString(" · ")

        b.tvUpdated.text = when {
            hasNoDevice -> "Sin dispositivo vinculado"
            isOffline && r != null -> "Desconectado · Último dato ${relativeTime(r.timestamp)}"
            r != null -> "Actualizado ${relativeTime(r.timestamp)}"
            else -> getString(R.string.home_waiting)
        }
        renderConnectionBadge(isDemo, hasNoDevice, isOffline, c)

        // Recomendación principal y banner de alerta/offline
        val firmwareAction = r?.accionRiego
        val advice = Analyzer.irrigationAdvice(ctx, r, crop)
        val displayTitle = if (isOffline && r != null) "⚠️ Dispositivo Desconectado" else (firmwareAction ?: advice.title)
        val climaExtra = listOfNotNull(r?.climaEstado, r?.evaporacion?.let { "Evaporación: $it" }).joinToString(" · ")
        val offlineNotice = if (isOffline && r != null) "Sin señal ESP32. Mostrando última lectura de ${relativeTime(r.timestamp)}." else null
        val displaySubtitle = listOfNotNull(offlineNotice, climaExtra.ifEmpty { null }, advice.detail).joinToString("\n")

        val (adviceColor, adviceIcon) = when {
            isOffline -> R.color.status_bad to R.drawable.ic_warning
            firmwareAction?.contains("URGENTE", ignoreCase = true) == true -> R.color.status_bad to R.drawable.ic_water
            firmwareAction?.contains("PRONTO", ignoreCase = true) == true -> R.color.status_warn to R.drawable.ic_schedule
            firmwareAction?.contains("NO REGAR", ignoreCase = true) == true -> R.color.status_ok to R.drawable.ic_check
            else -> when (advice.type) {
                AdviceType.IRRIGATE_NOW -> R.color.status_bad to R.drawable.ic_water
                AdviceType.IRRIGATE_SOON -> R.color.status_warn to R.drawable.ic_schedule
                AdviceType.NO_IRRIGATION -> R.color.status_ok to R.drawable.ic_check
                AdviceType.EXCESS_WATER -> R.color.status_info to R.drawable.ic_warning
                AdviceType.NO_DATA -> R.color.text_secondary to R.drawable.ic_info
            }
        }
        val color = ContextCompat.getColor(ctx, adviceColor)
        b.bannerIcon.setImageResource(adviceIcon)
        b.bannerIcon.imageTintList = ColorStateList.valueOf(color)
        b.bannerCard.strokeColor = color
        b.bannerCard.strokeWidth = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_DIP, 2f, resources.displayMetrics
        ).toInt()
        b.bannerCard.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.surface))
        b.bannerTitle.text = displayTitle
        b.bannerSubtitle.text = displaySubtitle

        // Bento 1 (Izquierda): Medidor de Humedad del suelo
        b.gauge.setIdeal(crop.soil.min, crop.soil.max)
        if (r != null) {
            val level = Analyzer.level(r.soilMoisture, crop.soil)
            val soilColor = if (level == Level.HIGH) ContextCompat.getColor(ctx, R.color.status_info)
            else ctx.levelColor(level)
            b.gauge.arcColor = soilColor
            b.gauge.setValue(r.soilMoisture)
            b.tvSoilStatus.text = r.estado ?: Analyzer.levelLabel(ctx, level)
            b.tvSoilStatus.setTextColor(soilColor)
            b.rangeBar.markerColor = soilColor
            b.rangeBar.set(r.soilMoisture, crop.soil.min, crop.soil.max)
        } else {
            b.gauge.setValue(0f, animate = false)
            b.tvSoilStatus.text = getString(R.string.dash)
            b.rangeBar.clear()
        }
        b.tvSoilRange.text = getString(R.string.ideal_range, crop.soil.min, crop.soil.max, "%")

        // Bento 1 (Derecha): Tarjeta Rediseñada de Temperatura Ambiente
        if (r != null && !r.airTemp.isNaN()) {
            val tempVal = r.airTemp
            val level = Analyzer.level(tempVal, crop.airTemp)
            val tempColor = ctx.levelColor(level)

            b.tvTempValue.text = "${tempVal.fmt1()} °C"
            setPill(b.tvTempStatus, Analyzer.levelLabel(ctx, level), tempColor)

            // Coherencia de estado térmico: si supera el rango ideal ("Alto"), mostrar "TEMPERATURA ALTA"
            val climaText = when (level) {
                Level.HIGH -> "TEMPERATURA ALTA"
                Level.LOW -> "TEMPERATURA BAJA"
                Level.OPTIMAL -> r.climaEstado ?: "CLIMA SANO"
            }
            b.tvClimaEstado.text = climaText
            b.tvTempRange.text = "Rango ideal: ${crop.airTemp.min.fmt0()} – ${crop.airTemp.max.fmt0()} °C"
            b.rangeBarTemp.markerColor = tempColor
            b.rangeBarTemp.set(tempVal, crop.airTemp.min, crop.airTemp.max, minScale = 0f, maxScale = 50f)
        } else {
            b.tvTempValue.text = getString(R.string.dash)
            setPill(b.tvTempStatus, getString(R.string.dash), ContextCompat.getColor(ctx, R.color.text_secondary))
            b.tvClimaEstado.text = getString(R.string.dash)
            b.tvTempRange.text = "Rango ideal: ${crop.airTemp.min.fmt0()} – ${crop.airTemp.max.fmt0()} °C"
            b.rangeBarTemp.clear()
        }

        // Bento 2: Humedad de Aire y Estrés Hídrico (VPD)
        bindMetric(
            b.cardAirHum, R.drawable.ic_water, R.color.metric_air_hum, R.string.air_humidity,
            r?.airHumidity, "%", crop.airHumidity, ::fmt0Value
        )
        val vpd = r?.let { Analyzer.vpd(it.airTemp, it.airHumidity) }
        bindMetric(
            b.cardVpd, R.drawable.ic_air, R.color.metric_vpd, R.string.vpd,
            vpd, "kPa", Analyzer.VPD_RANGE, ::fmt2Value, vpdStyle = true
        )

        // Dispositivo ESP32 y Diagnóstico de Red
        renderDeviceCard(r, isOffline, hasNoDevice)

        // Mini gráfico 24h
        if (h != null && (h.id != chartHuertoId || now - lastChartLoad > 60_000L)) {
            chartHuertoId = h.id
            lastChartLoad = now
            loadChart(crop.soil)
        }
        if (h == null) b.chartMini.setData(emptyList(), "%", ContextCompat.getColor(ctx, R.color.metric_soil))
    }

    private fun renderConnectionBadge(
        isDemo: Boolean,
        hasNoDevice: Boolean,
        isOffline: Boolean,
        c: MainViewModel.Conn
    ) {
        val ctx = context ?: return
        val (text, color) = when {
            isDemo -> getString(R.string.conn_demo) to R.color.status_info
            hasNoDevice -> "Sin dispositivo" to R.color.status_warn
            isOffline -> "Dispositivo desconectado" to R.color.status_bad
            c is MainViewModel.Conn.Loading -> getString(R.string.conn_loading) to R.color.text_secondary
            else -> getString(R.string.conn_online) to R.color.status_ok
        }
        setPill(b.tvConn, text, ContextCompat.getColor(ctx, color))
    }

    private fun renderDeviceCard(r: SensorReading?, isOffline: Boolean, hasNoDevice: Boolean) {
        val ctx = context ?: return
        if (_binding == null) return

        if (r == null || r.battery < 0) {
            b.tvBattery.text = getString(R.string.dash)
            b.progressBattery.progress = 0
        } else {
            val voltageStr = if (!r.batteryVoltage.isNaN()) " (%.2fV)".format(r.batteryVoltage) else ""
            val realStr = if (r.batteryReal == false) " [USB/Est.]" else ""
            b.tvBattery.text = "${r.battery}%$voltageStr$realStr"
            b.progressBattery.progress = r.battery.coerceIn(0, 100)
            val color = when {
                r.battery < 20 -> R.color.status_bad
                r.battery < 40 -> R.color.status_warn
                else -> R.color.status_ok
            }
            b.progressBattery.setIndicatorColor(ContextCompat.getColor(ctx, color))
        }

        if (hasNoDevice || isOffline || r == null || r.rssi == 0) {
            b.tvRssi.text = if (isOffline) "Sin conexión" else getString(R.string.dash)
        } else {
            val quality = when {
                r.rssi > -60 -> R.string.signal_excellent
                r.rssi > -75 -> R.string.signal_good
                else -> R.string.signal_weak
            }
            b.tvRssi.text = getString(R.string.signal_value, getString(quality), r.rssi)
        }

        b.tvLastReading.text = when {
            hasNoDevice -> getString(R.string.dash)
            isOffline && r != null -> "Desconectado (${relativeTime(r.timestamp)})"
            r != null -> relativeTime(r.timestamp)
            else -> getString(R.string.dash)
        }
    }

    private fun fmt1Value(v: Float) = v.fmt1()
    private fun fmt0Value(v: Float) = v.fmt0()
    private fun fmt2Value(v: Float) = v.fmt2()

    private fun bindMetric(
        card: ItemMetricCardBinding,
        icon: Int,
        colorRes: Int,
        label: Int,
        value: Float?,
        unit: String,
        range: Range,
        formatter: (Float) -> String,
        vpdStyle: Boolean = false
    ) {
        val ctx = context ?: return
        if (_binding == null) return
        val accent = ContextCompat.getColor(ctx, colorRes)
        card.metricIcon.setImageResource(icon)
        card.metricIcon.imageTintList = ColorStateList.valueOf(accent)
        card.metricLabel.setText(label)
        if (value == null || value.isNaN()) {
            card.metricValue.text = getString(R.string.dash)
            setPill(card.metricStatus, getString(R.string.dash), ContextCompat.getColor(ctx, R.color.text_secondary))
            return
        }
        card.metricValue.text = "${formatter(value)} $unit"
        val level = Analyzer.level(value, range)
        val text = if (vpdStyle) Analyzer.vpdLabel(ctx, level) else Analyzer.levelLabel(ctx, level)
        setPill(card.metricStatus, text, ctx.levelColor(level))
    }

    private fun loadChart(idealSoil: Range) {
        viewLifecycleOwner.lifecycleScope.launch {
            val list = vm.history(System.currentTimeMillis() - 24L * 3600 * 1000, 96)
            _binding?.chartMini?.setData(
                list.map { ChartPoint(it.timestamp, it.soilMoisture) },
                "%",
                ContextCompat.getColor(requireContext(), R.color.metric_soil),
                idealSoil.min, idealSoil.max
            )
        }
    }

    private fun scanQrAndSaveHuerto() {
        val options = arrayOf("Escanear con Cámara", "Seleccionar de la Galería")
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Añadir Dispositivo QR")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> startCameraScan()
                    1 -> pickQrImageLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
            }
            .show()
    }

    private fun startCameraScan() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        val scanner = GmsBarcodeScanning.getClient(requireContext(), options)

        scanner.startScan()
            .addOnSuccessListener { barcode ->
                barcode.rawValue?.let { scannedUrl ->
                    vm.linkDevice(scannedUrl) { _, msg ->
                        Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .addOnFailureListener { e ->
                Toast.makeText(requireContext(), "Error al escanear: ${e.message}", Toast.LENGTH_SHORT).show()
            }
    }

    private fun setPill(tv: TextView, text: String, color: Int) {
        tv.text = text
        tv.setTextColor(color)
        tv.backgroundTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(color, 36))
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}
