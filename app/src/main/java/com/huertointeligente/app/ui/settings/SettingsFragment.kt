package com.huertointeligente.app.ui.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.navigation.fragment.findNavController
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.huertointeligente.app.BuildConfig
import com.huertointeligente.app.R
import com.huertointeligente.app.data.model.DataSourceMode
import com.huertointeligente.app.databinding.FragmentSettingsBinding
import com.huertointeligente.app.ui.MainViewModel
import com.huertointeligente.app.work.MonitorWorker

class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val b get() = _binding!!
    private val vm: MainViewModel by activityViewModels()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return b.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val prefs = vm.prefs

        b.rgSource.check(if (prefs.mode == DataSourceMode.HTTP) R.id.rb_http else R.id.rb_simulated)
        b.rgSource.setOnCheckedChangeListener { _, id ->
            val mode = if (id == R.id.rb_http) DataSourceMode.HTTP else DataSourceMode.SIMULATED
            vm.setDataSourceMode(mode)
        }

        b.btnManualLink.setOnClickListener {
            showManualLinkDialog()
        }
        b.btnUnlinkDevice.setOnClickListener {
            vm.unlinkDevice()
            Toast.makeText(requireContext(), "Dispositivo desvinculado", Toast.LENGTH_SHORT).show()
        }

        b.rowWifiHelp.setOnClickListener {
            showWifiHelpDialog()
        }

        b.sliderPoll.value = prefs.pollSeconds.toFloat().coerceIn(5f, 120f)
        b.tvPoll.text = getString(R.string.poll_seconds, prefs.pollSeconds)
        b.sliderPoll.addOnChangeListener { _, value, fromUser ->
            b.tvPoll.text = getString(R.string.poll_seconds, value.toInt())
            if (fromUser) {
                prefs.pollSeconds = value.toInt()
                vm.onPollChanged()
            }
        }

        b.switchNotifications.isChecked = prefs.notificationsEnabled
        b.switchNotifications.setOnCheckedChangeListener { _, checked ->
            prefs.notificationsEnabled = checked
        }

        b.switchBackground.isChecked = prefs.backgroundMonitoring
        b.switchBackground.setOnCheckedChangeListener { _, checked ->
            prefs.backgroundMonitoring = checked
            MonitorWorker.setEnabled(requireContext(), checked)
        }

        b.switchAutoLot.isChecked = prefs.autoLotDetection
        b.switchAutoLot.setOnCheckedChangeListener { _, checked ->
            prefs.autoLotDetection = checked
        }

        b.rowHuertos.setOnClickListener { findNavController().navigate(R.id.huertosFragment) }
        b.rowAbout.setOnClickListener { showAbout() }
        b.tvVersion.text = getString(R.string.version_fmt, BuildConfig.VERSION_NAME)

        b.btnRegen.setOnClickListener {
            vm.regenerateDemo()
            Toast.makeText(requireContext(), R.string.demo_regenerated, Toast.LENGTH_SHORT).show()
        }
        b.btnClear.setOnClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.confirm_clear_title)
                .setMessage(R.string.confirm_clear_msg)
                .setPositiveButton(R.string.delete) { _, _ ->
                    vm.clearHistory()
                    Toast.makeText(requireContext(), R.string.history_cleared, Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun showWifiHelpDialog() {
        val message = """
            📍 Pasos para conectar tu equipo FieldTech a Wi-Fi:

            1️⃣ Mantén presionado el botón BOOT de tu ESP32-S durante 4 segundos (o si el equipo es nuevo). La pantalla LCD mostrará la red 'FieldTech-Config'.
            2️⃣ Conecta tu teléfono a la red Wi-Fi llamada 'FieldTech-Config'.
            3️⃣ Abre el portal web que aparece automáticamente (o ingresa a 192.168.4.1 en tu navegador).
            4️⃣ Selecciona tu red Wi-Fi doméstica/hotspot e ingresa la contraseña.
            5️⃣ Una vez guardado, el ESP32-S se conectará a internet y a Firebase. ¡Escanea el código QR en la app para ver tus datos en tiempo real!
        """.trimIndent()

        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Guía de Configuración Wi-Fi")
            .setMessage(message)
            .setPositiveButton("Entendido", null)
            .show()
    }

    private fun showManualLinkDialog() {
        val input = EditText(requireContext()).apply {
            hint = "Ej: a4cf1298b102 o A4:CF:12:98:B1:02"
            setPadding(48, 32, 48, 32)
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Vincular Dispositivo (ID o QR)")
            .setMessage("Ingresa el ID de la placa ESP32 (ej. a4cf1298b102) o la dirección MAC:")
            .setView(input)
            .setPositiveButton("Vincular") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isNotEmpty()) {
                    vm.linkDevice(text) { _, msg ->
                        Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showAbout() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.about_title)
            .setMessage(getString(R.string.about_message, getString(R.string.version_fmt, BuildConfig.VERSION_NAME)))
            .setPositiveButton(R.string.ok, null)
            .show()
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}
