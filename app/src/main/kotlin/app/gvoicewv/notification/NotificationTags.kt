package app.gvoicewv.notification

/**
 * Namespaces a web-notification tag with its owning account so two accounts that
 * happen to use the same tag cannot cancel or replace each other's notifications. A null/blank
 * account id (legacy single-account path) leaves the tag untouched.
 */
internal object NotificationTags {
    private const val PREFIX = "acct:"

    fun resolve(accountId: String?, tag: String): String =
        if (accountId.isNullOrBlank()) tag else "$PREFIX$accountId:$tag"
}