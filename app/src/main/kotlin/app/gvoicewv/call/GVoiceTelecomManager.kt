package app.gvoicewv.call

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.telecom.DisconnectCause
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import androidx.core.content.ContextCompat
import app.gvoicewv.R

/**
 * Coordinates Android Telecom self-managed [PhoneAccount] registration and call lifecycle
 * reporting so Bluetooth HFP car kits, Android Auto, Wear OS, and carrier-call arbitration
 * recognize Gevie calls alongside [CallAudioRouter].
 */
internal object GVoiceTelecomManager {

    private const val PHONE_ACCOUNT_ID = "gvoice_wv_self_managed"
    internal const val EXTRA_ACCOUNT_ID = "gvoice_account_id"
    internal const val EXTRA_CALLER_TITLE = "gvoice_caller_title"
    internal const val EXTRA_CALLER_NUMBER = "gvoice_caller_number"

    data class PendingTelecomCall(
        val isIncoming: Boolean,
        val accountId: String,
        val callerTitle: String,
        val callerNumber: String?,
    )

    private val lock = Any()

    @Volatile
    private var accountRegistered = false

    @Volatile
    private var pendingCall: PendingTelecomCall? = null

    @Volatile
    private var activeConnection: GVoiceConnection? = null

    fun isTelecomSupported(context: Context): Boolean {
        val pm = context.packageManager
        if (!pm.hasSystemFeature(PackageManager.FEATURE_CONNECTION_SERVICE)) return false
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.MANAGE_OWN_CALLS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun ensurePhoneAccountRegistered(context: Context): PhoneAccountHandle? {
        val appContext = context.applicationContext
        if (!isTelecomSupported(appContext)) return null
        val tm = appContext.getSystemService(TelecomManager::class.java) ?: return null
        val handle = phoneAccountHandle(appContext)
        if (!accountRegistered) {
            runCatching {
                val account = PhoneAccount.builder(handle, appContext.getString(R.string.app_name))
                    .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                    .addSupportedUriScheme(PhoneAccount.SCHEME_TEL)
                    .setShortDescription(appContext.getString(R.string.telecom_account_description))
                    .build()
                tm.registerPhoneAccount(account)
                accountRegistered = true
            }
        }
        return if (accountRegistered) handle else null
    }

    fun reportIncomingCall(
        context: Context,
        accountId: String,
        callerTitle: String,
        callerNumber: String?,
    ): Boolean {
        val appContext = context.applicationContext
        val handle = ensurePhoneAccountRegistered(appContext) ?: return false
        val tm = appContext.getSystemService(TelecomManager::class.java) ?: return false

        val dialable = normalizeTelTarget(callerNumber)
        val extras = Bundle().apply {
            putString(EXTRA_ACCOUNT_ID, accountId)
            putString(EXTRA_CALLER_TITLE, callerTitle)
            if (dialable != null) {
                putString(EXTRA_CALLER_NUMBER, dialable)
                putParcelable(
                    TelecomManager.EXTRA_INCOMING_CALL_ADDRESS,
                    Uri.fromParts(PhoneAccount.SCHEME_TEL, dialable, null),
                )
            }
        }

        synchronized(lock) {
            pendingCall = PendingTelecomCall(
                isIncoming = true,
                accountId = accountId,
                callerTitle = callerTitle,
                callerNumber = dialable,
            )
        }

        val reported = runCatching {
            tm.addNewIncomingCall(handle, extras)
            true
        }.getOrElse {
            synchronized(lock) { pendingCall = null }
            false
        }
        return reported
    }

    @SuppressLint("MissingPermission")
    fun reportOutgoingCall(
        context: Context,
        accountId: String,
        callerTitle: String?,
        callerNumber: String?,
    ): Boolean {
        val appContext = context.applicationContext
        if (activeConnection != null) return true
        val handle = ensurePhoneAccountRegistered(appContext) ?: return false
        val tm = appContext.getSystemService(TelecomManager::class.java) ?: return false
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.MANAGE_OWN_CALLS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }

        val dialable = normalizeTelTarget(callerNumber) ?: "voice"
        val callUri = Uri.fromParts(PhoneAccount.SCHEME_TEL, dialable, null)
        val outgoingExtras = Bundle().apply {
            putString(EXTRA_ACCOUNT_ID, accountId)
            putString(EXTRA_CALLER_TITLE, callerTitle.orEmpty())
            putString(EXTRA_CALLER_NUMBER, dialable)
        }
        val placeExtras = Bundle().apply {
            putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, handle)
            putBundle(TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS, outgoingExtras)
        }

        synchronized(lock) {
            pendingCall = PendingTelecomCall(
                isIncoming = false,
                accountId = accountId,
                callerTitle = callerTitle.orEmpty(),
                callerNumber = dialable,
            )
        }

        val placed = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !tm.isOutgoingCallPermitted(handle)) {
                false
            } else {
                tm.placeCall(callUri, placeExtras)
                true
            }
        }.getOrElse {
            synchronized(lock) { pendingCall = null }
            false
        }
        if (!placed) {
            synchronized(lock) { pendingCall = null }
        }
        return placed
    }

    internal fun consumePendingCall(expectedIncoming: Boolean): PendingTelecomCall? =
        synchronized(lock) {
            val current = pendingCall ?: return null
            if (current.isIncoming != expectedIncoming) return null
            pendingCall = null
            current
        }

    internal fun setActiveConnection(connection: GVoiceConnection?) {
        synchronized(lock) {
            val previous = activeConnection
            if (previous != null && previous !== connection) {
                previous.disconnectLocally(DisconnectCause(DisconnectCause.CANCELED))
            }
            activeConnection = connection
        }
    }

    internal fun clearConnectionIfSame(connection: GVoiceConnection) {
        synchronized(lock) {
            if (activeConnection === connection) {
                activeConnection = null
            }
        }
    }

    fun markCallActive() {
        activeConnection?.markActive()
    }

    fun markCallDisconnected(causeCode: Int = DisconnectCause.LOCAL) {
        synchronized(lock) {
            pendingCall = null
            activeConnection?.disconnectLocally(DisconnectCause(causeCode))
            activeConnection = null
        }
    }

    fun requestAudioRoute(context: Context, route: CallAudioRoute) {
        activeConnection?.requestRoute(context.applicationContext, route)
    }

    fun setMuted(muted: Boolean) {
        activeConnection?.setLocallyMuted(muted)
    }

    fun hasActiveConnection(): Boolean = activeConnection != null

    private fun phoneAccountHandle(context: Context): PhoneAccountHandle =
        PhoneAccountHandle(
            ComponentName(context, GVoiceConnectionService::class.java),
            PHONE_ACCOUNT_ID,
        )

    private fun normalizeTelTarget(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val filtered = buildString {
            for (ch in raw.trim()) {
                if (ch.isDigit() || (ch == '+' && isEmpty())) {
                    append(ch)
                }
            }
        }
        return filtered.takeIf { it.count { c -> c.isDigit() } >= 3 }
    }
}
