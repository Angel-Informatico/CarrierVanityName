package gay.nullby.carriername

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.IBinder
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import gay.nullby.carriername.databinding.FragmentTargetBinding
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors

class TargetFragment : Fragment() {
    private var _binding: FragmentTargetBinding? = null
    private val binding get() = _binding!!

    private val executor = Executors.newSingleThreadExecutor()

    private var simSlots: List<CarrierConfigApplier.SimSlotInfo> = emptyList()
    private var selectedSubId: Int = -1

    private var shellService: IShellRunnerService? = null
    private var serviceBound = false
    private var isBusy = false

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(requireContext().packageName, ShellRunnerService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("runner")
            .debuggable(false)
            .version(3)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            shellService = IShellRunnerService.Stub.asInterface(service)
            serviceBound = true
            val uid = runCatching { shellService?.uid ?: -1 }.getOrDefault(-1)
            activity?.runOnUiThread {
                if (_binding != null) {
                    updateStatus("Shizuku conectado (UID=$uid). Listo para aplicar vía Instrumentation (no persistente).")
                    updateButtonsEnabled()
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shellService = null
            serviceBound = false
            activity?.runOnUiThread {
                if (_binding != null) {
                    updateStatus("Servicio de Shizuku desconectado.")
                    updateButtonsEnabled()
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentTargetBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        refreshSimSlots()

        binding.subSelection.setOnCheckedChangeListener { _, checkedId ->
            when (checkedId) {
                R.id.sub1_button -> if (simSlots.isNotEmpty()) selectedSubId = simSlots[0].subId
                R.id.sub2_button -> if (simSlots.size > 1) selectedSubId = simSlots[1].subId
            }
        }

        binding.buttonSet.setOnClickListener {
            val text = binding.textEntry.text.toString()
            if (text.isEmpty()) {
                Toast.makeText(context, R.string.error_empty_name, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            executeCarrierAction(CarrierConfigApplier.ACTION_SET, text)
        }

        binding.buttonReset.setOnClickListener {
            executeCarrierAction(CarrierConfigApplier.ACTION_RESET, "")
        }

        binding.buttonCopyAdb.setOnClickListener {
            copyAdbCommandToClipboard()
        }

        binding.buttonRefresh.setOnClickListener {
            refreshSimSlots()
            Toast.makeText(context, R.string.sim_refreshed, Toast.LENGTH_SHORT).show()
        }

        bindShizukuIfAvailable()
    }

    private fun refreshSimSlots() {
        val ctx = context ?: return
        simSlots = CarrierConfigApplier.getActiveSimSlots(ctx)
        Log.d(TAG, "Detected SIM slots: $simSlots")

        if (simSlots.isEmpty()) {
            selectedSubId = -1
            binding.sub1Button.visibility = View.VISIBLE
            binding.sub1Button.text = getString(R.string.no_sim_detected)
            binding.sub1Button.isEnabled = false
            binding.sub2Button.visibility = View.GONE
            updateStatus("No se detectó ninguna SIM activa.")
            return
        }

        val slot1 = simSlots[0]
        binding.sub1Button.visibility = View.VISIBLE
        binding.sub1Button.isEnabled = true
        binding.sub1Button.text = getString(
            R.string.sim_label_format,
            slot1.slotIndex + 1,
            slot1.carrierName,
            slot1.subId
        )

        if (simSlots.size > 1) {
            val slot2 = simSlots[1]
            binding.sub2Button.visibility = View.VISIBLE
            binding.sub2Button.isEnabled = true
            binding.sub2Button.text = getString(
                R.string.sim_label_format,
                slot2.slotIndex + 1,
                slot2.carrierName,
                slot2.subId
            )
        } else {
            binding.sub2Button.visibility = View.GONE
        }

        if (selectedSubId == -1 || simSlots.none { it.subId == selectedSubId }) {
            selectedSubId = slot1.subId
            binding.sub1Button.isChecked = true
        }
    }

    private fun bindShizukuIfAvailable() {
        val ready = runCatching {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        if (!ready) {
            updateStatus(getString(R.string.status_adb_only))
            updateButtonsEnabled()
            return
        }

        updateStatus(getString(R.string.status_connecting_shizuku))
        try {
            Shizuku.bindUserService(userServiceArgs, serviceConnection)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to bind Shizuku UserService", t)
            updateStatus("Error conectando Shizuku UserService: ${t.javaClass.simpleName}: ${t.message}")
        }
        updateButtonsEnabled()
    }

    private fun executeCarrierAction(action: String, name: String) {
        if (selectedSubId < 0) {
            Toast.makeText(context, R.string.no_sim_detected, Toast.LENGTH_SHORT).show()
            return
        }

        val runner = shellService
        if (runner == null) {
            val cmd = CarrierConfigApplier.buildAdbCommand(action, selectedSubId, name)
            updateStatus("Shizuku no está conectado. Usa 'Copiar comando ADB' y ejecútalo desde el PC:\n\n$cmd")
            Toast.makeText(context, R.string.shizuku_not_connected_toast, Toast.LENGTH_LONG).show()
            return
        }

        isBusy = true
        updateButtonsEnabled()
        updateStatus("Ejecutando instrumentation (subId=$selectedSubId, action=$action)...")

        val encodedName = CarrierConfigApplier.encodeNameBase64(name)
        val subId = selectedSubId

        executor.execute {
            val rawOutput = try {
                runner.runInstrumentation(action, subId, encodedName)
            } catch (t: Throwable) {
                "EXIT=-1\n${t.javaClass.simpleName}: ${t.message}"
            }

            activity?.runOnUiThread {
                if (_binding == null) return@runOnUiThread
                isBusy = false
                updateButtonsEnabled()
                handleInstrumentationOutput(action, name, rawOutput)
            }
        }
    }

    private fun handleInstrumentationOutput(action: String, name: String, rawOutput: String) {
        Log.d(TAG, "Instrumentation output:\n$rawOutput")
        val lines = rawOutput.lines()
        val status = lines.firstOrNull { it.startsWith("INSTRUMENTATION_RESULT: status=") }
            ?.substringAfter("INSTRUMENTATION_RESULT: status=")
            ?.trim()
        val message = lines.firstOrNull { it.startsWith("INSTRUMENTATION_RESULT: message=") }
            ?.substringAfter("INSTRUMENTATION_RESULT: message=")
            ?.trim()

        if (status == "ok") {
            if (action == CarrierConfigApplier.ACTION_RESET) {
                binding.textEntry.setText("")
            }
            Toast.makeText(
                context,
                if (action == CarrierConfigApplier.ACTION_SET) {
                    getString(R.string.toast_applied, name)
                } else {
                    getString(R.string.toast_reset)
                },
                Toast.LENGTH_SHORT
            ).show()
            updateStatus("OK: ${message ?: "Cambio aplicado"}")
            binding.root.postDelayed({
                if (_binding != null) refreshSimSlots()
            }, 600)
        } else {
            val detail = message ?: rawOutput.trim()
            Toast.makeText(context, R.string.toast_failed, Toast.LENGTH_LONG).show()
            updateStatus("ERROR:\n$detail")
        }
    }

    private fun copyAdbCommandToClipboard() {
        if (selectedSubId < 0) {
            Toast.makeText(context, R.string.no_sim_detected, Toast.LENGTH_SHORT).show()
            return
        }
        val text = binding.textEntry.text.toString()
        val action = if (text.isNotEmpty()) CarrierConfigApplier.ACTION_SET else CarrierConfigApplier.ACTION_RESET
        val cmd = CarrierConfigApplier.buildAdbCommand(action, selectedSubId, text)

        val clipboard = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("CarrierVanityName ADB", cmd))
        Toast.makeText(context, R.string.adb_command_copied, Toast.LENGTH_SHORT).show()
        updateStatus("Comando ADB copiado (${if (action == CarrierConfigApplier.ACTION_SET) "SET" else "RESET"}):\n\n$cmd")
    }

    private fun updateStatus(text: String) {
        binding.statusText.text = text
    }

    private fun updateButtonsEnabled() {
        val hasSim = selectedSubId >= 0
        binding.buttonSet.isEnabled = !isBusy && hasSim
        binding.buttonReset.isEnabled = !isBusy && hasSim
        binding.buttonCopyAdb.isEnabled = !isBusy && hasSim
        binding.buttonRefresh.isEnabled = !isBusy
    }

    override fun onDestroyView() {
        if (serviceBound) {
            runCatching { Shizuku.unbindUserService(userServiceArgs, serviceConnection, true) }
            serviceBound = false
            shellService = null
        }
        super.onDestroyView()
        _binding = null
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "TargetFragment"
    }
}
