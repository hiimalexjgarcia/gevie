package app.gvoicewv.call

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import app.gvoicewv.MainActivity
import app.gvoicewv.R
import app.gvoicewv.intent.IntentRouter
import app.gvoicewv.ui.GVoiceTheme

/**
 * Translucent prompt displayed when [GVoiceCallRedirectionService] is set to `ASK_EVERY_TIME`,
 * letting the user place the call via Gevie VoIP or pass it back to the device carrier.
 */
class CallRedirectionPromptActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val phoneNumber = intent?.getStringExtra(EXTRA_PHONE_NUMBER)?.trim().orEmpty()
        if (phoneNumber.isEmpty()) {
            finish()
            return
        }

        setContent {
            GVoiceTheme {
                AlertDialog(
                    onDismissRequest = { finish() },
                    title = { Text(stringResource(R.string.redirection_prompt_title)) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(stringResource(R.string.redirection_prompt_body, phoneNumber))
                            Button(
                                onClick = { placeWithGVoice(phoneNumber) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.redirection_prompt_gvoice))
                            }
                            OutlinedButton(
                                onClick = { placeWithCarrier(phoneNumber) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.redirection_prompt_carrier))
                            }
                        }
                    },
                    confirmButton = {},
                    dismissButton = {
                        TextButton(onClick = { finish() }) {
                            Text(stringResource(R.string.redirection_prompt_cancel))
                        }
                    },
                )
            }
        }
    }

    private fun placeWithGVoice(phoneNumber: String) {
        val intent = Intent(this, MainActivity::class.java).apply {
            action = IntentRouter.ACTION_DIAL
            data = "tel:${Uri.encode(phoneNumber)}".toUri()
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        runCatching { startActivity(intent) }
        finish()
    }

    @SuppressLint("MissingPermission")
    private fun placeWithCarrier(phoneNumber: String) {
        CallRedirectionBypass.recordBypass(phoneNumber)
        val hasCallPhone = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CALL_PHONE,
        ) == PackageManager.PERMISSION_GRANTED
        val action = if (hasCallPhone) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(action, "tel:${Uri.encode(phoneNumber)}".toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { startActivity(intent) }
        finish()
    }

    companion object {
        const val EXTRA_PHONE_NUMBER = "extra_phone_number"
    }
}
