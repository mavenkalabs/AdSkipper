package com.mavenkalabs.adskipper.handler.impl

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.mavenkalabs.adskipper.handler.EventHandler

class ScreenshottingHandler(service: AccessibilityService): EventHandler(
    service,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val mutingKeywords = listOf("skip in", "send to")

    private val clickExclusionKeywords = listOf("skip in")

    private val clickKeywords = listOf("skip", "next", "skip survey")
    private var isProcessingFrame = false
    private val pollIntervalMs = 1200L
    private var packageName: String? = null

    private val hasTouch = service.packageManager?.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)?:false

    private val scanRunnable = object : Runnable {
        override fun run() {
            if (service.rootInActiveWindow.packageName == packageName) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !isProcessingFrame) {
                    captureAndScanRegion()
                }

                handler.postDelayed(this, pollIntervalMs)
            }
        }
    }

    override fun handle(
        event: AccessibilityEvent,
        rootNode: AccessibilityNodeInfo
    ) {
        packageName = event.packageName?.toString()
        handler.postDelayed(scanRunnable, pollIntervalMs)
    }

    override fun close() {
        handler.removeCallbacks(scanRunnable)
        recognizer.close()

        super.close()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun captureAndScanRegion() {
        isProcessingFrame = true

        service.takeScreenshot(
            Display.DEFAULT_DISPLAY,
            service.mainExecutor,
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val hardwareBuffer = screenshot.hardwareBuffer
                    val hardwareBitmap = Bitmap.wrapHardwareBuffer(
                        hardwareBuffer,
                        screenshot.colorSpace
                    )
                    hardwareBuffer.close()

                    if (hardwareBitmap == null) {
                        isProcessingFrame = false
                        return
                    }

                    // Convert hardware bitmap to software so it can be cropped
                    val fullSoftwareBitmap = hardwareBitmap.copy(Bitmap.Config.ARGB_8888, false)
                    hardwareBitmap.recycle()

                    val width = fullSoftwareBitmap.width
                    val height = fullSoftwareBitmap.height

                    val cropRect = Rect(
                        (width * 0.75f).toInt(),
                        (height * 0.80f).toInt(),
                        width,
                        height
                    )

                    val croppedBitmap = Bitmap.createBitmap(
                        fullSoftwareBitmap,
                        cropRect.left,
                        cropRect.top,
                        cropRect.width(),
                        cropRect.height()
                    )
                    // Immediately free the full-screen bitmap to keep memory low
                    fullSoftwareBitmap.recycle()

                    runOcrOnCrop(croppedBitmap, cropRect)
                }

                override fun onFailure(errorCode: Int) {
                    Log.w(TAG, "Screenshot failed with code: $errorCode")
                    isProcessingFrame = false
                }
            }
        )
    }

    private fun runOcrOnCrop(croppedBitmap: Bitmap, cropRect: Rect) {
        val image = InputImage.fromBitmap(croppedBitmap, 0)

        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                var mute = false
                for (block in visionText.textBlocks) {
                    for (line in block.lines) {
                        val text = line.text.trim().lowercase()
                        val box = line.boundingBox ?: continue

                        if (clickKeywords.any { text.contains(it) } && !clickExclusionKeywords.any { text.contains(it)}) {
                            Log.d(TAG, "click keyword found $text")
                            if (hasTouch) {
                                val screenX = cropRect.left + box.centerX().toFloat()
                                val screenY = cropRect.top + box.centerY().toFloat()

                                Log.d(TAG, "Touch available - tapped at ($screenX, $screenY)")
                                tapAt(screenX, screenY)
                                break
                            } else {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    Log.d(TAG, "Touch unavailable - using D-Pad")

                                    service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_CENTER)
                                }
                            }

                            mute = false
                            break
                        } else if (mutingKeywords.any { text.contains(it)}) {
                            Log.d(TAG, "Muting keyword found $text")

                            mute = true
                            break
                        }
                    }
                }

                toggleMute(mute)
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "OCR error: ${e.message}")
            }
            .addOnCompleteListener {
                croppedBitmap.recycle()
                isProcessingFrame = false
            }
    }

    companion object {
        private val TAG: String = ScreenshottingHandler::class.java.getName()
    }
}