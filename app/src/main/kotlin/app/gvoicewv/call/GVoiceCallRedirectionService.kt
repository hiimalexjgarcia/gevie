package app.gvoicewv.call

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.telecom.CallRedirectionService
import android.telecom.PhoneAccountHandle
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import app.gvoicewv.MainActivity
import app.gvoicewv.data.AppPreferences
import app.gvoicewv.data.CallRedirectionMode
import app.gvoicewv.intent.IntentRouter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Intercepts outbound calls from the stock Phone / Contacts apps when the user selects Gevie
 * as the system `ROLE_CALL_REDIRECTION` provider and enables redirection in Options.
 * Emergency numbers, short codes, and carrier-bypassed retries always pass through unmodified.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class GVoiceCallRedirectionService : CallRedirectionService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onPlaceCall(
        handle: Uri,
        initialPhoneAccount: PhoneAccountHandle,
        allowInteractiveResponse: Boolean,
    ) {
        val rawNumber = handle.schemeSpecificPart.orEmpty()
        val normalized = CallRedirectionPolicy.normalizeNumber(rawNumber)
        val bypassed = CallRedirectionBypass.consumeIfMatches(normalized)

        val telephony = getSystemService(TelephonyManager::class.java)
        val isEmergency = runCatching {
            telephony?.isEmergencyNumber(rawNumber) == true
        }.getOrDefault(false)
        val networkIso = runCatching { telephony?.networkCountryIso }.getOrNull()

        serviceScope.launch {
            val mode = withTimeoutOrNull(2_000L) {
                runCatching {
                    AppPreferences(applicationContext).settings.first().callRedirectionMode
                }.getOrDefault(CallRedirectionMode.OFF)
            } ?: CallRedirectionMode.OFF

            val decision = CallRedirectionPolicy.decide(
                mode = mode,
                rawNumber = normalized,
                isEmergencyNumber = isEmergency,
                networkCountryIso = networkIso,
                allowInteractiveResponse = allowInteractiveResponse,
                bypassed = bypassed,
            )

            when (decision) {
                CallRedirectionDecision.PLACE_UNMODIFIED -> placeCallUnmodified()

                CallRedirectionDecision.REDIRECT_TO_GVOICE -> {
                    cancelCall()
                    val dialIntent = Intent(applicationContext, MainActivity::class.java).apply {
                        action = IntentRouter.ACTION_DIAL
                        data = "tel:${Uri.encode(normalized)}".toUri()
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP,
                        )
                    }
                    runCatching { startActivity(dialIntent) }
                }

                CallRedirectionDecision.ASK_USER -> {
                    cancelCall()
                    val promptIntent = Intent(
                        applicationContext,
                        CallRedirectionPromptActivity::class.java,
                    ).apply {
                        putExtra(CallRedirectionPromptActivity.EXTRA_PHONE_NUMBER, normalized)
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_CLEAR_TOP,
                        )
                    }
                    runCatching { startActivity(promptIntent) }
                }
            }
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
