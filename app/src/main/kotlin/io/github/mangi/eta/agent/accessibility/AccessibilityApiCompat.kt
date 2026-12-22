package io.github.mangi.eta.agent.accessibility

import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

internal fun AccessibilityNodeInfo.uniqueIdCompat(): String =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) uniqueId.orEmpty() else ""

internal fun AccessibilityEvent.sourceCompat(): AccessibilityNodeInfo? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) getSource(0) else source

internal fun scrollInDirectionActionIdOrNull(): Int? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_IN_DIRECTION.id
    } else {
        null
    }
