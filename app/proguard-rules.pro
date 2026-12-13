# ProGuard / R8 rules for Gevie.

# Retain line numbers with a sanitized source filename so release stack traces remain
# symbolizable using mapping.txt without leaking local build paths.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Keep enum constant names persisted to Jetpack DataStore or passed through Intent extras.
-keep enum app.gvoicewv.data.LayoutMode { *; }
-keep enum app.gvoicewv.data.ThemeMode { *; }
-keep enum app.gvoicewv.data.CallRedirectionMode { *; }
-keep enum app.gvoicewv.notification.NotificationCategory { *; }
