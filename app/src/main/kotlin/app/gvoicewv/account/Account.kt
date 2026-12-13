package app.gvoicewv.account

import androidx.webkit.Profile

/**
 * A single account session. Each account is backed by its own AndroidX WebKit
 * [Profile] (an isolated cookie jar + storage) so several accounts can stay signed in and
 * connected at the same time.
 *
 * The first account uses [DEFAULT_ID] and the process-wide default profile, which preserves the
 * original single-account cookie store; additional accounts get a private `acct_<id>` profile.
 */
data class Account(
    val id: String,
    val label: String,
    val profileName: String,
    val notificationsEnabled: Boolean = true,
) {
    companion object {
        const val DEFAULT_ID = "default"
        val DEFAULT_ACCOUNT = Account(
            id = DEFAULT_ID,
            label = "Account 1",
            profileName = Profile.DEFAULT_PROFILE_NAME,
        )

        /** Profile name for a non-default account id. */
        fun profileNameFor(id: String): String =
            if (id == DEFAULT_ID) Profile.DEFAULT_PROFILE_NAME else "acct_$id"
    }
}