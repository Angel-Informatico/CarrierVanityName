package gay.nullby.carriername

import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.app.UiAutomation
import android.os.Build
import android.os.Bundle
import android.util.Log

/**
 * In-process instrumentation runner launched via:
 *   am instrument -w --no-restart -e action set|reset -e subId <id> -e name_b64 <b64> \
 *     gay.nullby.carriername/gay.nullby.carriername.CarrierConfigInstrumentation
 *
 * Uses UiAutomation.adoptShellPermissionIdentity() so that CarrierConfigManager.overrideConfig()
 * is invoked from the app's own UID (not SHELL_UID) with persistent = false.
 */
class CarrierConfigInstrumentation : Instrumentation() {

    private var args: Bundle? = null

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        args = arguments
        start()
    }

    override fun onStart() {
        val result = Bundle()
        try {
            val arguments = args ?: Bundle()
            val action = arguments.getString(EXTRA_ACTION) ?: CarrierConfigApplier.ACTION_SET
            val subId = arguments.getString(EXTRA_SUB_ID)?.toIntOrNull()
                ?: throw IllegalArgumentException("Missing or invalid subId argument")

            val name = when {
                arguments.containsKey(EXTRA_NAME_B64) ->
                    CarrierConfigApplier.decodeNameBase64(arguments.getString(EXTRA_NAME_B64).orEmpty())
                arguments.containsKey(EXTRA_NAME) ->
                    arguments.getString(EXTRA_NAME).orEmpty()
                else -> ""
            }

            if (action == CarrierConfigApplier.ACTION_SET && name.isEmpty()) {
                throw IllegalArgumentException("Carrier name cannot be empty")
            }

            val uiAutomation = obtainUiAutomation()
                ?: throw IllegalStateException(
                    "UiAutomation unavailable. Launch using 'am instrument -w ...'."
                )

            executeWithAdoptedPermissions(uiAutomation) {
                when (action) {
                    CarrierConfigApplier.ACTION_SET -> {
                        CarrierConfigApplier.applyCarrierName(targetContext, subId, name)
                        result.putString(RESULT_STATUS, "ok")
                        result.putString(
                            RESULT_MESSAGE,
                            "Applied carrier name \"$name\" to subId=$subId (non-persistent)"
                        )
                    }
                    CarrierConfigApplier.ACTION_RESET -> {
                        CarrierConfigApplier.resetCarrierName(targetContext, subId)
                        result.putString(RESULT_STATUS, "ok")
                        result.putString(RESULT_MESSAGE, "Reset carrier name for subId=$subId")
                    }
                    else -> throw IllegalArgumentException("Unknown action: $action")
                }
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Instrumentation failed", t)
            result.putString(RESULT_STATUS, "error")
            result.putString(RESULT_MESSAGE, "${t.javaClass.simpleName}: ${t.message}")
        } finally {
            finish(Activity.RESULT_OK, result)
        }
    }

    private fun obtainUiAutomation(): UiAutomation? {
        val automation = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
            } else {
                getUiAutomation()
            }
        }.getOrNull()
        return automation ?: runCatching { getUiAutomation() }.getOrNull()
    }

    private fun executeWithAdoptedPermissions(uiAutomation: UiAutomation, block: () -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            block()
            return
        }

        // First try minimal permission set: MODIFY_PHONE_STATE + READ_PHONE_STATE
        val firstError: SecurityException = try {
            uiAutomation.adoptShellPermissionIdentity(
                Manifest.permission.MODIFY_PHONE_STATE,
                Manifest.permission.READ_PHONE_STATE
            )
            try {
                block()
                return
            } finally {
                runCatching { uiAutomation.dropShellPermissionIdentity() }
            }
        } catch (se: SecurityException) {
            Log.w(TAG, "Minimal permission adoption failed, retrying with full shell identity", se)
            se
        }

        // Fallback: adopt full shell permission identity in case OEM framework checks extra perms
        try {
            uiAutomation.adoptShellPermissionIdentity()
            try {
                block()
            } finally {
                runCatching { uiAutomation.dropShellPermissionIdentity() }
            }
        } catch (se: SecurityException) {
            if (firstError.message != se.message) {
                throw SecurityException("${se.message} (minimal attempt: ${firstError.message})", se)
            }
            throw se
        }
    }

    companion object {
        private const val TAG = "CarrierConfigInstr"
        const val EXTRA_ACTION = "action"
        const val EXTRA_SUB_ID = "subId"
        const val EXTRA_NAME = "name"
        const val EXTRA_NAME_B64 = "name_b64"
        const val RESULT_STATUS = "status"
        const val RESULT_MESSAGE = "message"
    }
}
