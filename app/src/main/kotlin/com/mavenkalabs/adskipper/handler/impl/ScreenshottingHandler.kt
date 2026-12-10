package com.mavenkalabs.adskipper.handler.impl

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import androidx.core.graphics.createBitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.mavenkalabs.adskipper.R
import com.mavenkalabs.adskipper.handler.EventHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import java.util.concurrent.atomic.AtomicBoolean

class ScreenshottingHandler(service: AccessibilityService): EventHandler(
    service,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    private val mutingKeywords = listOf(*service.resources.getStringArray(R.array.labels_muting_keywords))
    private val clickExclusionKeywords = listOf(*service.resources.getStringArray(R.array.labels_click_exclusion_keywords))
    private val clickKeywords = listOf(*service.resources.getStringArray(R.array.labels_click_keywords))
    private val isProcessingFrame = AtomicBoolean(false)
    private var packageName: String? = null
    private var lastClickTS = 0L
    private val hasTouch = service.packageManager?.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)?:false
    private val scanRunnable = object : Runnable {
        override fun run() {
            if (service.rootInActiveWindow.packageName == packageName) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    isProcessingFrame.compareAndSet(false,true)) {
                    captureAndScanRegion()
                }

                handler.postDelayed(this, POLL_INTERVAL_MS)
            }
        }
    }

    override fun handle(
        event: AccessibilityEvent,
        rootNode: AccessibilityNodeInfo
    ) {
        packageName = event.packageName?.toString()
        handler.post(scanRunnable)
    }

    override fun close() {
        handler.removeCallbacks(scanRunnable)
        recognizer.close()

        super.close()
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun captureAndScanRegion() {
        service.takeScreenshot(
            Display.DEFAULT_DISPLAY,
            Dispatchers.Default.asExecutor(),
            object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val hardwareBuffer = screenshot.hardwareBuffer
                    val hardwareBitmap = Bitmap.wrapHardwareBuffer(
                        hardwareBuffer,
                        screenshot.colorSpace
                    )
                    hardwareBuffer.close()

                    if (hardwareBitmap == null) {
                        isProcessingFrame.set(false)
                        return
                    }

                    // Convert hardware bitmap to software so it can be cropped
                    val fullSoftwareBitmap = hardwareBitmap.copy(Bitmap.Config.ARGB_8888, false)
                    hardwareBitmap.recycle()

                    val width = fullSoftwareBitmap.width
                    val height = fullSoftwareBitmap.height

                    val cropRectRight = Rect(
                        (width * 0.75f).toInt(),
                        (height * 0.80f).toInt(),
                        width,
                        height
                    )

                    val cropRectLeft = Rect(
                        0,
                        (height * 0.80f).toInt(),
                        (width * 0.25f).toInt(),
                        height
                    )

                    val croppedBitmap = fullSoftwareBitmap.combineRegionsForOcr(
                        listOf(cropRectLeft, cropRectRight)
                    )
                    // Immediately free the full-screen bitmap to keep memory low
                    fullSoftwareBitmap.recycle()

                    croppedBitmap?.let {
                        runOcrOnCrop(croppedBitmap, cropRectLeft, cropRectRight)
                    }
                }

                override fun onFailure(errorCode: Int) {
                    Log.w(TAG, "Screenshot failed with code: $errorCode")
                    isProcessingFrame.set(false)
                }
            }
        )
    }
    private fun runOcrOnCrop(croppedBitmap: Bitmap, cropRectLeft: Rect, cropRectRight: Rect) {
        val image = InputImage.fromBitmap(croppedBitmap, 0)

        recognizer.process(image)
            .addOnSuccessListener { visionText ->
                var mute = false
                var abortProcessing = false

                // check for muting first
                for (block in visionText.textBlocks) {
                    for (line in block.lines) {
                        val text = line.text.trim().lowercase()

                        if (mutingKeywords.any { text.trim().startsWith(it) }) {
                            Log.d(TAG, "Muting $text")
                            mute = true
                            abortProcessing = true
                            break
                        }
                    }

                    if (abortProcessing) break
                }

                toggleMute(mute)
                abortProcessing = false

                if (mute) {
                    for (block in visionText.textBlocks) {
                        for (line in block.lines) {
                            val text = line.text.trim().lowercase()
                            val box = line.boundingBox ?: continue

                            if ((System.currentTimeMillis() - lastClickTS) > APP_CLICK_QUIET_INTERVAL
                                && !clickExclusionKeywords.any { text.trim().startsWith(it) }
                                && clickKeywords.any { text.trim().startsWith(it) }) {
                                if (hasTouch) {
                                    val cropX = box.exactCenterX()
                                    val cropY = box.exactCenterY()

                                    var screenX : Float
                                    var screenY : Float
                                    if (cropY > cropRectLeft.height()) {
                                        // is inside left crop
                                        screenX = cropRectLeft.left + cropX
                                        screenY = cropRectLeft.top + cropY
                                    } else {
                                        // is inside right crop
                                        screenX = cropRectRight.left + cropX
                                        screenY = cropRectRight.top + (cropY - cropRectLeft.height())
                                    }

                                    tapAt(screenX, screenY)
                                } else {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_DPAD_CENTER)
                                    }
                                }

                                Log.d(TAG, "clicked $text")
                                lastClickTS = System.currentTimeMillis()
                                abortProcessing = true
                                break
                            }
                        }
                        if (abortProcessing) break
                    }
                }
            }
            .addOnFailureListener { e ->
                Log.e(TAG, "OCR error: ${e.message}")
            }
            .addOnCompleteListener {
                croppedBitmap.recycle()
                isProcessingFrame.set(false)
            }
    }


    fun Bitmap.combineRegionsForOcr(
        regions: List<Rect>,
    ): Bitmap? {
        // 1. Clamp regions to source bounds and filter out empty ones
        val validRegions = regions.mapNotNull { rect ->
            val safeLeft = rect.left.coerceIn(0, width)
            val safeTop = rect.top.coerceIn(0, height)
            val safeRight = rect.right.coerceIn(safeLeft, width)
            val safeBottom = rect.bottom.coerceIn(safeTop, height)
            if (safeRight > safeLeft && safeBottom > safeTop) {
                Rect(safeLeft, safeTop, safeRight, safeBottom)
            } else {
                null
            }
        }

        if (validRegions.isEmpty()) return null

        // 2. Calculate total dimensions for the combined bitmap
        val totalWidth = validRegions.maxOf { it.width() }
        val totalHeight = validRegions.sumOf { it.height() }

        // 3. Create the destination bitmap and fill with a solid background
        val combinedBitmap = createBitmap(totalWidth, totalHeight)
        val canvas = Canvas(combinedBitmap)

        // 4. Draw each source region directly onto the combined canvas
        var currentY = 0
        val destRect = Rect()

        for (srcRect in validRegions) {
            destRect.set(0, currentY, srcRect.width(), currentY + srcRect.height())
            canvas.drawBitmap(this, srcRect, destRect, null)
            currentY += srcRect.height()
        }

        return combinedBitmap
    }

    companion object {
        private val TAG: String = ScreenshottingHandler::class.java.getName()
        private const val POLL_INTERVAL_MS = 1200L    // 1.2 seconds
        private const val APP_CLICK_QUIET_INTERVAL = 3000L // 3 seconds
    }
}