package app.gvoicewv.notification

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.LocusIdCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import app.gvoicewv.MainActivity
import app.gvoicewv.R
import app.gvoicewv.call.CallAudioRoute
import app.gvoicewv.call.CallForegroundService
import app.gvoicewv.call.CallUiState
import app.gvoicewv.call.IncomingCallActionReceiver

/**
 * Builds the immutable [Notification] objects for incoming calls, messages (`MessagingStyle`
 * with inline reply, mark-as-read, Android Auto, Wear OS quick replies, and Bubbles), missed-call
 * callback alerts, voicemails, the keep-alive service, and the active-call foreground service.
 */
internal object NotificationBuilders {

    fun buildIncomingCallNotification(
        context: Context,
        callerTitle: String,
        callerSubtitle: String,
        accountLabel: String? = null,
        silenced: Boolean = false,
        channelIdOverride: String? = null,
        callerIcon: IconCompat? = null,
    ): Notification {
        NotificationHelper.ensureChannels(context)

        val defaultIncoming = context.getString(R.string.incoming_call_default_title)
        val cleanTitle = callerTitle.trim().ifBlank { defaultIncoming }
        val baseSubtitle = callerSubtitle.trim().ifBlank {
            if (cleanTitle.equals(defaultIncoming, ignoreCase = true)) {
                context.getString(R.string.app_name)
            } else {
                defaultIncoming
            }
        }
        val cleanSubtitle = if (silenced) {
            val silencedNote = context.getString(R.string.incoming_call_silenced_subtitle)
            if (baseSubtitle.isBlank()) silencedNote else "$baseSubtitle · $silencedNote"
        } else {
            baseSubtitle
        }
        val caller = Person.Builder()
            .setName(cleanTitle)
            .apply { if (callerIcon != null) setIcon(callerIcon) }
            .setImportant(true)
            .build()

        val fullScreenPendingIntent = activityPendingIntent(
            context,
            NotificationHelper.INCOMING_CALL_NOTIFICATION_ID,
            mainActivityIntent(
                context,
                action = NotificationHelper.ACTION_INCOMING_CALL_FULL_SCREEN,
                newTask = true,
            ),
        )
        val answerPendingIntent = activityPendingIntent(
            context,
            NotificationHelper.INCOMING_CALL_NOTIFICATION_ID + 1,
            mainActivityIntent(
                context,
                action = NotificationHelper.ACTION_ANSWER_INCOMING_CALL,
                newTask = true,
            ),
        )
        val declineIntent = Intent(context, IncomingCallActionReceiver::class.java).apply {
            action = NotificationHelper.ACTION_DECLINE_INCOMING_CALL
        }
        val declinePendingIntent = broadcastPendingIntent(
            context,
            NotificationHelper.INCOMING_CALL_NOTIFICATION_ID + 2,
            declineIntent,
        )

        val channelId = channelIdOverride ?: if (silenced) {
            NotificationChannels.CHANNEL_INCOMING_CALL_SILENCED
        } else {
            NotificationChannels.CHANNEL_INCOMING_CALL
        }
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_gv_notification)
            .setColor(NotificationHelper.BRAND_COLOR)
            .setContentTitle(cleanTitle)
            .setContentText(cleanSubtitle)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setSilent(silenced)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(fullScreenPendingIntent)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .setStyle(
                NotificationCompat.CallStyle.forIncomingCall(
                    caller,
                    declinePendingIntent,
                    answerPendingIntent,
                ),
            )

        NotificationHelper.applyAccountGroup(builder, accountLabel)

        return builder
            .build()
            .apply {
                if (!silenced) {
                    flags = flags or Notification.FLAG_INSISTENT
                }
            }
    }

    fun buildMessageNotification(
        context: Context,
        channelId: String,
        notifKey: String,
        tag: String,
        accountId: String?,
        accountLabel: String?,
        senderName: String,
        senderIcon: IconCompat?,
        messages: List<ConversationHistoryCache.CachedMessage>,
        shortcutId: String,
        bubblesEnabled: Boolean,
        onlyAlertOnce: Boolean = false,
        bubbleIcon: IconCompat? = null,
        rawSenderTitle: String = senderName,
        phoneNumber: String? = null,
        messageSnippet: String = "",
        conversationUrl: String? = null,
    ): Notification {
        val openPendingIntent = openNotificationPendingIntent(
            context = context,
            notifKey = notifKey,
            tag = tag,
            category = NotificationCategory.MESSAGES,
            accountId = accountId,
        )
        val resolvedBubbleIcon = bubbleIcon
            ?: NotificationAvatarFactory.createAdaptiveFallbackIcon(context, senderName)
        val resolvedSenderIcon = senderIcon ?: resolvedBubbleIcon

        val meUser = Person.Builder()
            .setName(accountLabel?.trim().takeUnless { it.isNullOrEmpty() }
                ?: context.getString(R.string.notif_me_label))
            .build()
        val remoteSender = Person.Builder()
            .setName(senderName)
            .setIcon(resolvedSenderIcon)
            .setImportant(true)
            .build()

        val style = NotificationCompat.MessagingStyle(meUser)
            .setConversationTitle(senderName)
            .setGroupConversation(false)

        for (entry in messages) {
            val author = if (entry.isSelf) meUser else remoteSender
            style.addMessage(entry.text, entry.timestampMs, author)
        }

        val quickReplies = context.resources.getStringArray(R.array.wearable_quick_replies)
        val remoteInput = RemoteInput.Builder(NotificationActionReceiver.KEY_TEXT_REPLY)
            .setLabel(context.getString(R.string.notif_reply_hint))
            .setChoices(quickReplies)
            .build()

        val replyIntent = receiverActionIntent(
            context = context,
            action = NotificationActionReceiver.ACTION_INLINE_REPLY,
            notifKey = notifKey,
            tag = tag,
            accountId = accountId,
            conversationTitle = senderName,
        )
        val replyPendingIntent = mutableBroadcastPendingIntent(
            context = context,
            requestCode = ("reply:$accountId:$tag").hashCode(),
            intent = replyIntent,
        )
        val replyAction = NotificationCompat.Action.Builder(
            0,
            context.getString(R.string.notif_action_reply),
            replyPendingIntent,
        )
            .addRemoteInput(remoteInput)
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .setAllowGeneratedReplies(true)
            .build()

        val markReadIntent = receiverActionIntent(
            context = context,
            action = NotificationActionReceiver.ACTION_MARK_AS_READ,
            notifKey = notifKey,
            tag = tag,
            accountId = accountId,
            conversationTitle = senderName,
        )
        val markReadPendingIntent = broadcastPendingIntent(
            context = context,
            requestCode = ("read:$accountId:$tag").hashCode(),
            intent = markReadIntent,
        )
        val markReadAction = NotificationCompat.Action.Builder(
            0,
            context.getString(R.string.notif_action_mark_as_read),
            markReadPendingIntent,
        )
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()

        val dismissedIntent = receiverActionIntent(
            context = context,
            action = NotificationActionReceiver.ACTION_NOTIFICATION_DISMISSED,
            notifKey = notifKey,
            tag = tag,
            accountId = accountId,
            conversationTitle = senderName,
        )
        val dismissedPendingIntent = broadcastPendingIntent(
            context = context,
            requestCode = ("dismiss:$accountId:$tag").hashCode(),
            intent = dismissedIntent,
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_gv_notification)
            .setColor(NotificationHelper.BRAND_COLOR)
            .setContentTitle(senderName)
            .setContentText(messages.lastOrNull()?.text.orEmpty())
            .setAutoCancel(true)
            .setOnlyAlertOnce(onlyAlertOnce)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(openPendingIntent)
            .setDeleteIntent(dismissedPendingIntent)
            .setStyle(style)
            .setShortcutId(shortcutId)
            .setLocusId(LocusIdCompat(shortcutId))
            .addAction(replyAction)
            .addAction(markReadAction)

        if (bubblesEnabled) {
            val bubbleIntent = Intent(context, BubbleActivity::class.java).apply {
                data = "gvoicewv://bubble/${Uri.encode(tag)}".toUri()
                putExtra(NotificationHelper.EXTRA_NOTIF_KEY, notifKey)
                putExtra(NotificationHelper.EXTRA_NOTIF_TAG, tag)
                putExtra(NotificationHelper.EXTRA_NOTIF_ACCOUNT, accountId)
                putExtra(BubbleActivity.EXTRA_CONVERSATION_TITLE, senderName)
                putExtra(BubbleActivity.EXTRA_RAW_SENDER_TITLE, rawSenderTitle)
                if (!phoneNumber.isNullOrBlank()) {
                    putExtra(BubbleActivity.EXTRA_PHONE_NUMBER, phoneNumber)
                }
                if (messageSnippet.isNotBlank()) {
                    putExtra(BubbleActivity.EXTRA_MESSAGE_SNIPPET, messageSnippet)
                }
                if (!conversationUrl.isNullOrBlank()) {
                    putExtra(BubbleActivity.EXTRA_CONVERSATION_URL, conversationUrl)
                }
            }
            val mutabilityFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE
            } else {
                0
            }
            val bubblePendingIntent = PendingIntent.getActivity(
                context,
                ("bubble:$accountId:$tag").hashCode(),
                bubbleIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or mutabilityFlag,
            )
            val bubbleMeta = NotificationCompat.BubbleMetadata.Builder(
                bubblePendingIntent,
                resolvedBubbleIcon,
            )
                .setDesiredHeight(600)
                .build()
            builder.setBubbleMetadata(bubbleMeta)
        }

        NotificationHelper.applyAccountGroup(builder, accountLabel)
        return builder.build()
    }

    fun buildAlertNotification(
        context: Context,
        channelId: String,
        action: BridgeIncomingAction.ShowNotification,
        accountId: String?,
        accountLabel: String?,
        resolvedTitle: String,
        resolvedPhoneNumber: String?,
    ): Notification {
        val contentIntent = openNotificationPendingIntent(
            context = context,
            notifKey = action.notifKey,
            tag = action.tag,
            category = action.category,
            accountId = accountId,
        )

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_gv_notification)
            .setColor(NotificationHelper.BRAND_COLOR)
            .setContentTitle(resolvedTitle)
            .setContentText(action.body)
            .setAutoCancel(true)
            .setOngoing(action.requireInteraction)
            .setPriority(
                if (action.category == NotificationCategory.VOICEMAIL) {
                    NotificationCompat.PRIORITY_DEFAULT
                } else {
                    NotificationCompat.PRIORITY_HIGH
                },
            )
            .setCategory(
                if (action.category == NotificationCategory.CALLS) {
                    NotificationCompat.CATEGORY_CALL
                } else {
                    NotificationCompat.CATEGORY_MESSAGE
                },
            )
            .setContentIntent(contentIntent)

        NotificationHelper.applyAccountGroup(builder, accountLabel)

        if (action.body.isNotBlank()) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(action.body))
        }

        if (action.isMissedCall && !resolvedPhoneNumber.isNullOrBlank()) {
            val callBackIntent = receiverActionIntent(
                context = context,
                action = NotificationActionReceiver.ACTION_CALL_BACK,
                notifKey = action.notifKey,
                tag = action.tag,
                accountId = accountId,
                conversationTitle = resolvedTitle,
            ).apply {
                putExtra(NotificationActionReceiver.EXTRA_PHONE_NUMBER, resolvedPhoneNumber)
            }
            val callBackPendingIntent = broadcastPendingIntent(
                context,
                ("callback:$accountId:${action.tag}").hashCode(),
                callBackIntent,
            )
            builder.addAction(
                0,
                context.getString(R.string.notif_action_call_back),
                callBackPendingIntent,
            )
        }

        return builder.build()
    }

    fun buildReconnectNotification(context: Context): Notification {
        NotificationHelper.ensureChannels(context)
        val contentIntent = activityPendingIntent(
            context,
            NotificationHelper.RECONNECT_NOTIFICATION_ID,
            mainActivityIntent(context, newTask = true),
        )
        return NotificationCompat.Builder(context, NotificationChannels.CHANNEL_RECONNECT)
            .setSmallIcon(R.drawable.ic_stat_gv_notification)
            .setColor(NotificationHelper.BRAND_COLOR)
            .setContentTitle(context.getString(R.string.notif_reconnect_title))
            .setContentText(context.getString(R.string.notif_reconnect_body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(contentIntent)
            .build()
    }

    fun buildKeepAliveNotification(context: Context): Notification {
        NotificationHelper.ensureChannels(context)

        val contentIntent = activityPendingIntent(
            context,
            NotificationHelper.KEEP_ALIVE_NOTIFICATION_ID,
            mainActivityIntent(context),
        )
        val stopIntent = Intent(context, KeepAliveService::class.java).apply {
            action = KeepAliveService.ACTION_STOP_KEEP_ALIVE
        }
        val stopPendingIntent = servicePendingIntent(
            context,
            NotificationHelper.KEEP_ALIVE_NOTIFICATION_ID + 1,
            stopIntent,
        )

        return NotificationCompat.Builder(context, NotificationChannels.CHANNEL_KEEP_ALIVE)
            .setSmallIcon(R.drawable.ic_stat_gv_notification)
            .setColor(NotificationHelper.BRAND_COLOR)
            .setContentTitle(context.getString(R.string.keep_alive_notif_title))
            .setContentText(context.getString(R.string.keep_alive_notif_text))
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(contentIntent)
            .addAction(0, context.getString(R.string.keep_alive_stop_action), stopPendingIntent)
            .build()
    }

    fun buildActiveCallNotification(context: Context, callState: CallUiState): Notification {
        NotificationHelper.ensureChannels(context)

        val contentIntent = activityPendingIntent(
            context,
            NotificationHelper.ACTIVE_CALL_NOTIFICATION_ID,
            mainActivityIntent(context),
        )
        val toggleSpeakerIntent = Intent(context, CallForegroundService::class.java).apply {
            action = CallForegroundService.ACTION_TOGGLE_SPEAKER
        }
        val toggleSpeakerPendingIntent = servicePendingIntent(
            context,
            NotificationHelper.ACTIVE_CALL_NOTIFICATION_ID + 1,
            toggleSpeakerIntent,
        )
        val endCallIntent = Intent(context, CallForegroundService::class.java).apply {
            action = CallForegroundService.ACTION_END_CALL
        }
        val endCallPendingIntent = servicePendingIntent(
            context,
            NotificationHelper.ACTIVE_CALL_NOTIFICATION_ID + 2,
            endCallIntent,
        )
        val toggleMuteIntent = Intent(context, CallForegroundService::class.java).apply {
            action = CallForegroundService.ACTION_TOGGLE_MUTE
        }
        val toggleMutePendingIntent = servicePendingIntent(
            context,
            NotificationHelper.ACTIVE_CALL_NOTIFICATION_ID + 3,
            toggleMuteIntent,
        )

        val routeRes = when (callState.activeRoute) {
            CallAudioRoute.EARPIECE -> R.string.call_audio_route_earpiece
            CallAudioRoute.SPEAKER -> R.string.call_audio_route_speaker
            CallAudioRoute.BLUETOOTH -> R.string.call_audio_route_bluetooth
            CallAudioRoute.WIRED_HEADSET -> R.string.call_audio_route_headset
        }
        val speakerActionRes = if (callState.activeRoute == CallAudioRoute.SPEAKER) {
            R.string.call_action_speaker_off
        } else {
            R.string.call_action_speaker_on
        }
        val muteActionRes = if (callState.isMuted) {
            R.string.call_action_unmute
        } else {
            R.string.call_action_mute
        }

        val callerLabel = callState.activeCallerName
            ?.trim()
            .orEmpty()
            .ifBlank { context.getString(R.string.active_call_notif_title) }
        val caller = Person.Builder()
            .setName(callerLabel)
            .setImportant(true)
            .build()

        val builder = NotificationCompat.Builder(context, NotificationChannels.CHANNEL_ACTIVE_CALL)
            .setSmallIcon(R.drawable.ic_stat_gv_notification)
            .setColor(NotificationHelper.BRAND_COLOR)
            .setContentTitle(callerLabel)
            .setContentText(context.getString(routeRes))
            .setOngoing(true)
            .setSilent(true)
            .setUsesChronometer(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setContentIntent(contentIntent)
            .setStyle(NotificationCompat.CallStyle.forOngoingCall(caller, endCallPendingIntent))
            .addAction(0, context.getString(speakerActionRes), toggleSpeakerPendingIntent)
            .addAction(0, context.getString(muteActionRes), toggleMutePendingIntent)

        val accountLabel = callState.accountLabel?.trim().orEmpty()
        if (accountLabel.isNotEmpty()) {
            builder.setSubText(accountLabel)
        }

        return builder.build()
    }

    private fun openNotificationPendingIntent(
        context: Context,
        notifKey: String,
        tag: String,
        category: NotificationCategory,
        accountId: String?,
    ): PendingIntent {
        val openIntent = Intent(context, MainActivity::class.java).apply {
            this.action = NotificationHelper.ACTION_OPEN_NOTIFICATION
            data = "gvoicewv://notif/${Uri.encode(tag)}".toUri()
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(NotificationHelper.EXTRA_NOTIF_KEY, notifKey)
            putExtra(NotificationHelper.EXTRA_NOTIF_TAG, tag)
            putExtra(NotificationHelper.EXTRA_NOTIF_CATEGORY, category.name)
            if (!accountId.isNullOrBlank()) putExtra(NotificationHelper.EXTRA_NOTIF_ACCOUNT, accountId)
        }
        return PendingIntent.getActivity(
            context,
            ("open:$accountId:$tag").hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun receiverActionIntent(
        context: Context,
        action: String,
        notifKey: String,
        tag: String,
        accountId: String?,
        conversationTitle: String,
    ): Intent =
        Intent(context, NotificationActionReceiver::class.java).apply {
            this.action = action
            data = "gvoicewv://notif_action/${Uri.encode(tag)}".toUri()
            putExtra(NotificationHelper.EXTRA_NOTIF_KEY, notifKey)
            putExtra(NotificationHelper.EXTRA_NOTIF_TAG, tag)
            if (!accountId.isNullOrBlank()) {
                putExtra(NotificationHelper.EXTRA_NOTIF_ACCOUNT, accountId)
            }
            putExtra(NotificationActionReceiver.EXTRA_CONVERSATION_TITLE, conversationTitle)
        }

    private fun mainActivityIntent(
        context: Context,
        action: String? = null,
        newTask: Boolean = false,
    ): Intent =
        Intent(context, MainActivity::class.java).apply {
            if (action != null) this.action = action
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (newTask) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    private fun activityPendingIntent(context: Context, requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun servicePendingIntent(context: Context, requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getService(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun broadcastPendingIntent(context: Context, requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun mutableBroadcastPendingIntent(context: Context, requestCode: Int, intent: Intent): PendingIntent {
        val mutabilityFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE
        } else {
            0
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or mutabilityFlag,
        )
    }
}
