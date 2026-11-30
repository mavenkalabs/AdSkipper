package com.mavenkalabs.adskipper.handler

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.mavenkalabs.adskipper.rules.BaseRule

abstract class EventHandler(val rule: BaseRule, val service: AccessibilityService): AutoCloseable {
    abstract fun handle(event: AccessibilityEvent, rootNode: AccessibilityNodeInfo)

    override fun close() {
    }
}