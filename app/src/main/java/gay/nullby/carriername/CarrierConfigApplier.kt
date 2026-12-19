package gay.nullby.carriername

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.IBinder
import android.os.PersistableBundle
import android.telephony.CarrierConfigManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.util.Base64
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.InvocationTargetException

object CarrierConfigApplier {
    const val APP_PACKAGE = "gay.nullby.carriername"
    const val INSTRUMENTATION_COMPONENT =
        "$APP_PACKAGE/gay.nullby.carriername.CarrierConfigInstrumentation"

    const val ACTION_SET = "set"
    const val ACTION_RESET = "reset"

    data class SimSlotInfo(
        val slotIndex: Int,
        val subId: Int,
        val carrierName: String
    )

    fun ensureHiddenApiBypass() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { HiddenApiBypass.addHiddenApiExemptions("") }
        }
    }

    /**
     * Applies ONLY the carrier display name override (non-persistent).
     * Intentionally does NOT touch SIM country ISO or VoLTE/IMS flags.
     */
    fun applyCarrierName(context: Context, subId: Int, name: String) {
        val bundle = PersistableBundle().apply {
            putBoolean(CarrierConfigManager.KEY_CARRIER_NAME_OVERRIDE_BOOL, true)
            putString(CarrierConfigManager.KEY_CARRIER_NAME_STRING, name)
        }
        invokeOverrideConfig(context, subId, bundle, persistent = false)
    }

    /**
     * Reverts the carrier display name override and clears in-memory overrides for subId.
     */
    fun resetCarrierName(context: Context, subId: Int) {
        val disableBundle = PersistableBundle().apply {
            putBoolean(CarrierConfigManager.KEY_CARRIER_NAME_OVERRIDE_BOOL, false)
            putString(CarrierConfigManager.KEY_CARRIER_NAME_STRING, "")
        }
        invokeOverrideConfig(context, subId, disableBundle, persistent = false)
        invokeOverrideConfig(context, subId, null, persistent = false)
    }

    @SuppressLint("BlockedPrivateApi", "PrivateApi")
    private fun invokeOverrideConfig(
        context: Context,
        subId: Int,
        overrides: PersistableBundle?,
        persistent: Boolean
    ) {
        ensureHiddenApiBypass()

        val configManager = context.getSystemService(CarrierConfigManager::class.java)
            ?: throw IllegalStateException("CarrierConfigManager system service unavailable")

        // Preferred path: invoke CarrierConfigManager.overrideConfig directly from the app UID
        // (with adopted shell permission identity via UiAutomation).
        try {
            val method3 = CarrierConfigManager::class.java.getDeclaredMethod(
                "overrideConfig",
                Int::class.javaPrimitiveType,
                PersistableBundle::class.java,
                Boolean::class.javaPrimitiveType
            )
            method3.isAccessible = true
            method3.invoke(configManager, subId, overrides, persistent)
            return
        } catch (e: InvocationTargetException) {
            throw (e.targetException ?: e)
        } catch (_: NoSuchMethodException) {
            // Fall through to 2-argument @SystemApi overload (which defaults to persistent = false)
        }

        try {
            val method2 = CarrierConfigManager::class.java.getDeclaredMethod(
                "overrideConfig",
                Int::class.javaPrimitiveType,
                PersistableBundle::class.java
            )
            method2.isAccessible = true
            method2.invoke(configManager, subId, overrides)
            return
        } catch (e: InvocationTargetException) {
            throw (e.targetException ?: e)
        } catch (_: NoSuchMethodException) {
            // Fall through to direct ICarrierConfigLoader binder call
        }

        invokeViaBinder(subId, overrides, persistent)
    }

    @SuppressLint("BlockedPrivateApi", "PrivateApi")
    private fun invokeViaBinder(
        subId: Int,
        overrides: PersistableBundle?,
        persistent: Boolean
    ) {
        try {
            val serviceManager = Class.forName("android.os.ServiceManager")
            val getService = serviceManager.getDeclaredMethod("getService", String::class.java)
            val binder = getService.invoke(null, Context.CARRIER_CONFIG_SERVICE) as? IBinder
                ?: throw IllegalStateException("Could not obtain carrier_config binder")

            val stubClass = Class.forName("com.android.internal.telephony.ICarrierConfigLoader\$Stub")
            val asInterface = stubClass.getDeclaredMethod("asInterface", IBinder::class.java)
            val loader = asInterface.invoke(null, binder)
                ?: throw IllegalStateException("ICarrierConfigLoader.Stub.asInterface returned null")

            val method = loader.javaClass.declaredMethods.firstOrNull { it.name == "overrideConfig" }
                ?: throw NoSuchMethodException("ICarrierConfigLoader.overrideConfig not found")
            method.isAccessible = true
            when (method.parameterTypes.size) {
                3 -> method.invoke(loader, subId, overrides, persistent)
                2 -> method.invoke(loader, subId, overrides)
                else -> throw NoSuchMethodException(
                    "Unexpected overrideConfig signature with ${method.parameterTypes.size} params"
                )
            }
        } catch (e: InvocationTargetException) {
            throw (e.targetException ?: e)
        }
    }

    fun encodeNameBase64(name: String): String {
        return Base64.encodeToString(name.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    }

    fun decodeNameBase64(encoded: String): String {
        if (encoded.isEmpty()) return ""
        return String(Base64.decode(encoded, Base64.DEFAULT), Charsets.UTF_8)
    }

    fun buildAdbCommand(action: String, subId: Int, name: String): String {
        val noRestart = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) " --no-restart" else ""
        val encoded = encodeNameBase64(name)
        return buildString {
            append("adb shell am instrument -w")
            append(noRestart)
            append(" -e ").append(CarrierConfigInstrumentation.EXTRA_ACTION).append(' ').append(action)
            append(" -e ").append(CarrierConfigInstrumentation.EXTRA_SUB_ID).append(' ').append(subId)
            if (action == ACTION_SET) {
                append(" -e ").append(CarrierConfigInstrumentation.EXTRA_NAME_B64).append(' ').append(encoded)
            }
            append(' ').append(INSTRUMENTATION_COMPONENT)
        }
    }

    fun getActiveSimSlots(context: Context): List<SimSlotInfo> {
        ensureHiddenApiBypass()
        val results = mutableListOf<SimSlotInfo>()
        val seenSubIds = mutableSetOf<Int>()

        for (slot in 0..1) {
            val subId = getSubIdForSlot(slot)
            if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID && subId >= 0 && seenSubIds.add(subId)) {
                results.add(SimSlotInfo(slot, subId, getCarrierNameBySubId(context, subId)))
            }
        }

        if (results.isEmpty()) {
            val fallbacks = listOf(
                SubscriptionManager.getDefaultVoiceSubscriptionId(),
                SubscriptionManager.getDefaultDataSubscriptionId()
            ).distinct()
            for ((index, subId) in fallbacks.withIndex()) {
                if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID && subId >= 0 && seenSubIds.add(subId)) {
                    results.add(SimSlotInfo(index, subId, getCarrierNameBySubId(context, subId)))
                }
            }
        }

        return results
    }

    @SuppressLint("BlockedPrivateApi", "DiscouragedPrivateApi", "PrivateApi")
    fun getSubIdForSlot(slotIndex: Int): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val subId = runCatching { SubscriptionManager.getSubscriptionId(slotIndex) }
                .getOrDefault(SubscriptionManager.INVALID_SUBSCRIPTION_ID)
            if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                return subId
            }
        }

        return runCatching {
            val method = SubscriptionManager::class.java.getDeclaredMethod(
                "getSubId",
                Int::class.javaPrimitiveType
            )
            method.isAccessible = true
            val ids = method.invoke(null, slotIndex) as? IntArray
            if (ids != null && ids.isNotEmpty()) ids[0] else SubscriptionManager.INVALID_SUBSCRIPTION_ID
        }.getOrDefault(SubscriptionManager.INVALID_SUBSCRIPTION_ID)
    }

    fun getCarrierNameBySubId(context: Context, subId: Int): String {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            ?: return ""
        val subTm = runCatching { tm.createForSubscriptionId(subId) }.getOrDefault(tm)
        val networkName = runCatching { subTm.networkOperatorName }.getOrNull().orEmpty()
        if (networkName.isNotBlank()) return networkName
        val simName = runCatching { subTm.simOperatorName }.getOrNull().orEmpty()
        if (simName.isNotBlank()) return simName
        return "Unknown"
    }
}
