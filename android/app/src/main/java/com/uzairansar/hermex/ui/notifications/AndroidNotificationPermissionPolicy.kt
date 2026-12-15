package com.uzairansar.hermex.ui.notifications

object AndroidNotificationPermissionPolicy {
    private const val POST_NOTIFICATIONS_SDK = 33

    /** What Android currently lets Hermex ask: never asked, granted, or refused. */
    enum class AuthorizationStatus { NotDetermined, Authorized, Denied }

    fun canPostNotifications(sdkInt: Int, permissionGranted: Boolean): Boolean =
        sdkInt < POST_NOTIFICATIONS_SDK || permissionGranted

    /**
     * The Android answer to iOS `UNAuthorizationStatus` for the notification offer
     * (`NotificationOffer.decide`, #863). A missing runtime permission is undetermined
     * until a request was recorded, then denied; pre-Android 13 needs no runtime permission,
     * while a disabled app notification switch is denied either way.
     */
    fun authorizationStatus(
        sdkInt: Int,
        permissionGranted: Boolean,
        notificationsEnabled: Boolean,
        hasRequestedPermission: Boolean,
    ): AuthorizationStatus = when {
        !canPostNotifications(sdkInt, permissionGranted) ->
            if (hasRequestedPermission) AuthorizationStatus.Denied else AuthorizationStatus.NotDetermined
        !notificationsEnabled -> AuthorizationStatus.Denied
        else -> AuthorizationStatus.Authorized
    }
}
