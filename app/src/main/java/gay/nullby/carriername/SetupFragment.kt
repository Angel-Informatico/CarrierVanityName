package gay.nullby.carriername

import android.content.pm.PackageManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import gay.nullby.carriername.databinding.FragmentSetupBinding
import rikka.shizuku.Shizuku

class SetupFragment : Fragment() {

    private var _binding: FragmentSetupBinding? = null
    private val binding get() = _binding!!

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        view?.post { handleShizukuConnected() }
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { _, grantResult ->
            view?.post {
                if (isAdded && grantResult == PackageManager.PERMISSION_GRANTED) {
                    navigateToTarget()
                }
            }
        }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSetupBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        Shizuku.addBinderReceivedListener(binderReceivedListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)

        if (Shizuku.pingBinder()) {
            handleShizukuConnected()
        } else {
            binding.shizukuStatus.setText(R.string.shizuku_status_waiting)
        }

        binding.buttonFirst.setOnClickListener {
            if (Shizuku.pingBinder()) {
                if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    navigateToTarget()
                } else {
                    Shizuku.requestPermission(0)
                }
            }
        }

        binding.buttonAdbMode.setOnClickListener {
            navigateToTarget()
        }
    }

    private fun handleShizukuConnected() {
        val b = _binding ?: return
        if (!Shizuku.pingBinder()) return

        if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            navigateToTarget()
        } else {
            b.buttonFirst.isEnabled = true
            b.shizukuStatus.setText(R.string.shizuku_status_ready)
        }
    }

    private fun navigateToTarget() {
        if (!isAdded) return
        val navController = findNavController()
        if (navController.currentDestination?.id == R.id.FirstFragment) {
            navController.navigate(R.id.action_setup_to_target)
        }
    }

    override fun onDestroyView() {
        Shizuku.removeBinderReceivedListener(binderReceivedListener)
        Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        super.onDestroyView()
        _binding = null
    }
}
