package com.uzairansar.hermex.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraCapturePolicyTest {
    @Test
    fun flashCyclesAutoOnOff() {
        assertEquals(CameraFlashMode.On, CameraCapturePolicy.nextFlashMode(CameraFlashMode.Auto))
        assertEquals(CameraFlashMode.Off, CameraCapturePolicy.nextFlashMode(CameraFlashMode.On))
        assertEquals(CameraFlashMode.Auto, CameraCapturePolicy.nextFlashMode(CameraFlashMode.Off))
    }

    @Test
    fun facingFlipTogglesCamera() {
        assertEquals(CameraFacing.Front, CameraCapturePolicy.toggledFacing(CameraFacing.Back))
        assertEquals(CameraFacing.Back, CameraCapturePolicy.toggledFacing(CameraFacing.Front))
    }

    @Test
    fun zoomStaysWithinTenTimesWideAngleFraming() {
        val bounds = CameraCapturePolicy.zoomBounds(minimumZoom = 1f, maximumZoom = 30f)
        assertEquals(CameraZoomBounds(1f, 10f), bounds)
        assertEquals(1f, CameraCapturePolicy.initialZoom(bounds), 0.001f)
        assertEquals(1f, CameraCapturePolicy.initialZoom(CameraCapturePolicy.zoomBounds(0.5f, 10f)), 0.001f)
        assertEquals(10f, CameraCapturePolicy.clampZoom(25f, bounds), 0.001f)
        assertEquals(1f, CameraCapturePolicy.clampZoom(0.2f, bounds), 0.001f)
        assertEquals(4f, CameraCapturePolicy.zoomForPinch(2f, 2f, bounds), 0.001f)
        assertEquals(2f, CameraCapturePolicy.zoomForPinch(2f, Float.NaN, bounds), 0.001f)
    }

    @Test
    fun backCameraPrefersVirtualMultiLensThenCloseFocus() {
        val wide = CameraDescriptor("0", CameraFacing.Back, false, true, 5f)
        val multi = CameraDescriptor("2", CameraFacing.Back, true, true, 2f)
        val front = CameraDescriptor("1", CameraFacing.Front, false, false, 5f)
        assertEquals(multi, CameraCapturePolicy.selectCamera(listOf(wide, multi, front), CameraFacing.Back))
        assertEquals(front, CameraCapturePolicy.selectCamera(listOf(wide, multi, front), CameraFacing.Front))
        assertNull(CameraCapturePolicy.selectCamera(listOf(wide), CameraFacing.Front))
        assertTrue(CameraCapturePolicy.selectCamera(emptyList(), CameraFacing.Back) == null)
    }

    @Test
    fun captureRotationAccountsForFacingAndDisplayRotation() {
        assertEquals(90, CameraCapturePolicy.captureRotation(90, 0, CameraFacing.Back))
        assertEquals(180, CameraCapturePolicy.captureRotation(90, 1, CameraFacing.Back))
        assertEquals(0, CameraCapturePolicy.captureRotation(90, 1, CameraFacing.Front))
        assertEquals(180, CameraCapturePolicy.captureRotation(90, 3, CameraFacing.Front))
    }
}
