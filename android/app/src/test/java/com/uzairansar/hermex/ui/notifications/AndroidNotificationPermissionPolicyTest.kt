package com.uzairansar.hermex.ui.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidNotificationPermissionPolicyTest {
    @Test
    fun preAndroid13DoesNotRequireRuntimePermission() {
        assertTrue(AndroidNotificationPermissionPolicy.canPostNotifications(32, permissionGranted = false))
    }

    @Test
    fun Android13AndLaterRequireGrantedPermission() {
        assertFalse(AndroidNotificationPermissionPolicy.canPostNotifications(33, permissionGranted = false))
        assertTrue(AndroidNotificationPermissionPolicy.canPostNotifications(34, permissionGranted = true))
    }

    @Test
    fun authorizationStatusDistinguishesNeverAskedFromDenied() {
        assertEquals(
            AndroidNotificationPermissionPolicy.AuthorizationStatus.NotDetermined,
            AndroidNotificationPermissionPolicy.authorizationStatus(
                sdkInt = 34,
                permissionGranted = false,
                notificationsEnabled = false,
                hasRequestedPermission = false,
            ),
        )
        assertEquals(
            AndroidNotificationPermissionPolicy.AuthorizationStatus.Denied,
            AndroidNotificationPermissionPolicy.authorizationStatus(
                sdkInt = 34,
                permissionGranted = false,
                notificationsEnabled = false,
                hasRequestedPermission = true,
            ),
        )
    }

    @Test
    fun authorizationStatusIsAuthorizedWhenPermissionAndSwitchAreOn() {
        assertEquals(
            AndroidNotificationPermissionPolicy.AuthorizationStatus.Authorized,
            AndroidNotificationPermissionPolicy.authorizationStatus(
                sdkInt = 34,
                permissionGranted = true,
                notificationsEnabled = true,
                hasRequestedPermission = true,
            ),
        )
        assertEquals(
            AndroidNotificationPermissionPolicy.AuthorizationStatus.Authorized,
            AndroidNotificationPermissionPolicy.authorizationStatus(
                sdkInt = 32,
                permissionGranted = false,
                notificationsEnabled = true,
                hasRequestedPermission = false,
            ),
        )
        assertEquals(
            AndroidNotificationPermissionPolicy.AuthorizationStatus.Denied,
            AndroidNotificationPermissionPolicy.authorizationStatus(
                sdkInt = 32,
                permissionGranted = true,
                notificationsEnabled = false,
                hasRequestedPermission = true,
            ),
        )
    }
}
