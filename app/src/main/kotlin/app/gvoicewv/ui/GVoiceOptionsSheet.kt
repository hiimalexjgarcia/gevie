package app.gvoicewv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Message
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Voicemail
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gvoicewv.R
import app.gvoicewv.account.Account
import app.gvoicewv.data.CallRedirectionMode
import app.gvoicewv.data.LayoutMode
import app.gvoicewv.data.ThemeMode
import app.gvoicewv.data.WrapperSettings

private const val VOICE_CALLS_URL = "https://voice.google.com/u/0/calls"
private const val VOICE_MESSAGES_URL = "https://voice.google.com/u/0/messages"
private const val VOICE_VOICEMAIL_URL = "https://voice.google.com/u/0/voicemail"
private const val VOICE_SETTINGS_URL = "https://voice.google.com/u/0/settings"

/** Account list with select / add / rename / remove and a per-account notifications toggle. */
@Composable
internal fun AccountsSection(
    accounts: List<Account>,
    activeAccountId: String,
    onSelectAccount: (String) -> Unit,
    onAddAccount: (String) -> Unit,
    onRemoveAccount: (String) -> Unit,
    onToggleAccountNotifications: (String, Boolean) -> Unit,
    onRenameAccount: (String, String) -> Unit = { _, _ -> },
) {
    var renaming by remember { mutableStateOf<Account?>(null) }
    var renameText by remember { mutableStateOf("") }

    if (renaming != null) {
        val target = renaming!!
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.account_rename_title)) },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.account_name_label)) },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onRenameAccount(target.id, renameText)
                    renaming = null
                }) { Text(stringResource(R.string.account_save)) }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.dismiss)) }
            },
        )
    }
    Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(R.string.accounts_section_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(onClick = { onAddAccount("Account ${accounts.size + 1}") }) {
                Text(stringResource(R.string.account_add))
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        accounts.forEach { account ->
            ListItem(
                headlineContent = { Text(account.label) },
                supportingContent = {
                    Text(
                        stringResource(
                            if (account.notificationsEnabled) {
                                R.string.account_notifications_on
                            } else {
                                R.string.account_notifications_off
                            },
                        ) + if (account.id == activeAccountId) " · Active" else "",
                    )
                },
                leadingContent = {
                    Icon(imageVector = Icons.Rounded.Person, contentDescription = null)
                },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = account.id == activeAccountId,
                            onClick = { onSelectAccount(account.id) },
                        )
                        Switch(
                            checked = account.notificationsEnabled,
                            onCheckedChange = { enabled -> onToggleAccountNotifications(account.id, enabled) },
                        )
                        TextButton(onClick = {
                            renameText = account.label
                            renaming = account
                        }) { Text(stringResource(R.string.account_rename)) }
                        if (account.id != Account.DEFAULT_ID) {
                            IconButton(onClick = { onRemoveAccount(account.id) }) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = stringResource(R.string.account_remove),
                                )
                            }
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectAccount(account.id) },
            )
        }
    }
}

/** Scrollable options sheet: status, accounts, quick jump, layout, theme, and notifications. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OptionsBottomSheetContent(
    currentUrl: String,
    isOnline: Boolean,
    settings: WrapperSettings,
    accounts: List<Account>,
    activeAccountId: String,
    onSelectAccount: (String) -> Unit,
    onAddAccount: (String) -> Unit,
    onRemoveAccount: (String) -> Unit,
    onToggleAccountNotifications: (String, Boolean) -> Unit,
    onRenameAccount: (String, String) -> Unit,
    notificationsAllowed: Boolean,
    ignoringBatteryOptimizations: Boolean,
    canUseBackgroundWindow: Boolean,
    onSelectLayoutMode: (LayoutMode) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onToggleBackgroundNotifications: (Boolean) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onQuickNavigate: (String) -> Unit,
    onReload: () -> Unit,
    onOpenExternalBrowser: () -> Unit,
    callRedirectionSupported: Boolean = false,
    callRedirectionRoleHeld: Boolean = false,
    onToggleHighContrast: (Boolean) -> Unit = {},
    onToggleBubbles: (Boolean) -> Unit = {},
    onToggleContactEnrichment: (Boolean) -> Unit = {},
    onSelectCallRedirectionMode: (CallRedirectionMode) -> Unit = {},
    onRequestCallRedirectionRole: () -> Unit = {},
    onOpenNotificationChannels: () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 24.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.titleMedium,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(
                                color = if (isOnline) Color(0xFF16A34A) else MaterialTheme.colorScheme.error,
                                shape = CircleShape,
                            ),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(if (isOnline) R.string.status_online else R.string.status_offline),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = currentUrl,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        AccountsSection(
            accounts = accounts,
            activeAccountId = activeAccountId,
            onSelectAccount = onSelectAccount,
            onAddAccount = onAddAccount,
            onRemoveAccount = onRemoveAccount,
            onToggleAccountNotifications = onToggleAccountNotifications,
            onRenameAccount = onRenameAccount,
        )

        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(
                text = stringResource(R.string.quick_jump_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AssistChip(
                    onClick = { onQuickNavigate(VOICE_CALLS_URL) },
                    label = { Text(stringResource(R.string.jump_calls)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Call,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
                AssistChip(
                    onClick = { onQuickNavigate(VOICE_MESSAGES_URL) },
                    label = { Text(stringResource(R.string.jump_messages)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Message,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
                AssistChip(
                    onClick = { onQuickNavigate(VOICE_VOICEMAIL_URL) },
                    label = { Text(stringResource(R.string.jump_voicemail)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Voicemail,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
                AssistChip(
                    onClick = { onQuickNavigate(VOICE_SETTINGS_URL) },
                    label = { Text(stringResource(R.string.jump_voice_settings)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
            }
        }

        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(
                text = stringResource(R.string.layout_mode_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(6.dp))
            val layoutOptions = listOf(
                LayoutMode.MOBILE_OPTIMIZED to stringResource(R.string.layout_mobile),
                LayoutMode.DESKTOP_WIDE to stringResource(R.string.layout_desktop),
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                layoutOptions.forEachIndexed { index, (mode, label) ->
                    SegmentedButton(
                        selected = settings.layoutMode == mode,
                        onClick = { onSelectLayoutMode(mode) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = layoutOptions.size),
                    ) {
                        Text(label)
                    }
                }
            }
        }

        Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(
                text = stringResource(R.string.theme_mode_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(6.dp))
            val themeOptions = listOf(
                ThemeMode.SYSTEM to stringResource(R.string.theme_system),
                ThemeMode.LIGHT to stringResource(R.string.theme_light),
                ThemeMode.DARK to stringResource(R.string.theme_dark),
            )
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                themeOptions.forEachIndexed { index, (mode, label) ->
                    SegmentedButton(
                        selected = settings.themeMode == mode,
                        onClick = { onSelectThemeMode(mode) },
                        shape = SegmentedButtonDefaults.itemShape(index = index, count = themeOptions.size),
                    ) {
                        Text(label)
                    }
                }
            }
        }

        Column(modifier = Modifier.padding(top = 8.dp)) {
            Text(
                text = stringResource(R.string.notifications_section_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.bg_notifications_title)) },
                supportingContent = { Text(stringResource(R.string.bg_notifications_subtitle)) },
                trailingContent = {
                    Switch(
                        checked = settings.backgroundNotifications,
                        onCheckedChange = onToggleBackgroundNotifications,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleBackgroundNotifications(!settings.backgroundNotifications) },
            )
            if (!notificationsAllowed) {
                OutlinedButton(
                    onClick = onRequestNotificationPermission,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                ) {
                    Text(stringResource(R.string.allow_notifications_button))
                }
            }
            if (settings.backgroundNotifications && !ignoringBatteryOptimizations) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.battery_unrestricted_title)) },
                    supportingContent = { Text(stringResource(R.string.battery_unrestricted_subtitle)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenBatterySettings),
                )
            }
            if (settings.backgroundNotifications && accounts.size > 1 && !canUseBackgroundWindow) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.overlay_permission_title)) },
                    supportingContent = { Text(stringResource(R.string.overlay_permission_subtitle)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenOverlaySettings),
                )
            }
            if (notificationsAllowed) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.manage_notification_channels_title)) },
                    supportingContent = { Text(stringResource(R.string.manage_notification_channels_subtitle)) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onOpenNotificationChannels),
                )
            }
        }

        Column(modifier = Modifier.padding(top = 8.dp)) {
            Text(
                text = stringResource(R.string.native_integrations_section_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.high_contrast_title)) },
                supportingContent = { Text(stringResource(R.string.high_contrast_subtitle)) },
                trailingContent = {
                    Switch(
                        checked = settings.highContrast,
                        onCheckedChange = onToggleHighContrast,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleHighContrast(!settings.highContrast) },
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.bubbles_enabled_title)) },
                supportingContent = { Text(stringResource(R.string.bubbles_enabled_subtitle)) },
                trailingContent = {
                    Switch(
                        checked = settings.bubblesEnabled,
                        onCheckedChange = onToggleBubbles,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleBubbles(!settings.bubblesEnabled) },
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.contact_enrichment_title)) },
                supportingContent = { Text(stringResource(R.string.contact_enrichment_subtitle)) },
                trailingContent = {
                    Switch(
                        checked = settings.contactEnrichmentEnabled,
                        onCheckedChange = onToggleContactEnrichment,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleContactEnrichment(!settings.contactEnrichmentEnabled) },
            )
            if (callRedirectionSupported) {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    Text(
                        text = stringResource(R.string.call_redirection_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    val redirectionOptions = listOf(
                        CallRedirectionMode.OFF to stringResource(R.string.call_redirection_off),
                        CallRedirectionMode.ALL_CALLS to stringResource(R.string.call_redirection_all),
                        CallRedirectionMode.INTERNATIONAL_ONLY to stringResource(R.string.call_redirection_intl),
                        CallRedirectionMode.ASK_EVERY_TIME to stringResource(R.string.call_redirection_ask),
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        redirectionOptions.forEachIndexed { index, (mode, label) ->
                            SegmentedButton(
                                selected = settings.callRedirectionMode == mode,
                                onClick = { onSelectCallRedirectionMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = redirectionOptions.size,
                                ),
                            ) {
                                Text(label)
                            }
                        }
                    }
                }
                if (settings.callRedirectionMode != CallRedirectionMode.OFF && !callRedirectionRoleHeld) {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.call_redirection_role_title)) },
                        supportingContent = { Text(stringResource(R.string.call_redirection_role_subtitle)) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onRequestCallRedirectionRole),
                    )
                }
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        ListItem(
            headlineContent = { Text(stringResource(R.string.reload_page)) },
            leadingContent = {
                Icon(imageVector = Icons.Rounded.Refresh, contentDescription = null)
            },
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onReload),
        )

        ListItem(
            headlineContent = { Text(stringResource(R.string.open_in_browser)) },
            leadingContent = {
                Icon(imageVector = Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null)
            },
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenExternalBrowser),
        )
    }
}