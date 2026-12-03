package com.example.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.JarvisApplication
import com.example.ai.ActionExecutionResult
import com.example.ai.CompactUiNode
import com.example.ai.JarvisActionType
import com.example.ai.JarvisPlannedAction
import com.example.ai.ScreenSnapshot
import com.example.ai.SmartScreenAnalyser
import com.example.data.repo.AppPackageRepository
import com.example.data.repo.AppUiKnowledgeRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.ArrayDeque
import kotlin.coroutines.resume

private const val TAG = "JarvisAccessibility"

class JarvisAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set

        private const val MAX_INTERACTIVE_NODES = 75
        private const val MAX_TRAVERSAL_NODES = 380

        private val SENSITIVE_FIELD_REGEX = Regex(
            "\\b(password|passcode|pin|mpin|otp|one.?time|verification.?code|cvv|cvc|card.?number|credit.?card|debit.?card|expiry|exp.?date|routing.?number|ssn|secret)\\b",
            RegexOption.IGNORE_CASE
        )
    }

    private val _windowPackageFlow = MutableStateFlow("unknown")
    private val _lastUiChangeAtFlow = MutableStateFlow(0L)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        (application as? JarvisApplication)?.stateBus?.setAccessibilityConnected(true)
        Log.i(TAG, "JarvisAccessibilityService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (!pkg.isNullOrBlank()) {
                    _windowPackageFlow.value = pkg
                    SmartScreenAnalyser.invalidateTreeDeduplication()
                }
                _lastUiChangeAtFlow.value = System.currentTimeMillis()
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> {
                _lastUiChangeAtFlow.value = System.currentTimeMillis()
            }
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "JarvisAccessibilityService interrupted")
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
        }
        (application as? JarvisApplication)?.stateBus?.setAccessibilityConnected(false)
    }

    suspend fun awaitWindowChange(
        expectedPackageOrLabel: String = "",
        previousPkg: String = _windowPackageFlow.value,
        timeoutMs: Long = 3500L
    ): Boolean {
        val targetLower = expectedPackageOrLabel.trim().lowercase()
        val matched = withTimeoutOrNull(timeoutMs) {
            _windowPackageFlow.first { current ->
                if (current == "unknown" || current == packageName) return@first false
                if (targetLower.isNotBlank()) {
                    current.lowercase().contains(targetLower) || current != previousPkg
                } else {
                    current != previousPkg
                }
            }
        }
        if (matched != null) {
            // Brief settle for target views inside the new window
            delay(320L)
            return true
        }
        return false
    }

    private fun isForegroundAppAllowed(packageName: String): Boolean {
        val app = application as? JarvisApplication
        return if (app != null) {
            app.appPackageRepo.isPackageAllowed(packageName)
        } else {
            !AppPackageRepository.isSensitiveFinanceOrBankingApp(packageName, "")
        }
    }

    fun captureCompactScreen(): ScreenSnapshot {
        val started = System.currentTimeMillis()
        val dm = resources.displayMetrics
        val screenW = dm.widthPixels.coerceAtLeast(1)
        val screenH = dm.heightPixels.coerceAtLeast(1)

        val root = try {
            rootInActiveWindow
        } catch (e: Exception) {
            Log.e(TAG, "rootInActiveWindow failed", e)
            null
        } ?: return ScreenSnapshot(
            packageName = _windowPackageFlow.value,
            elements = emptyList(),
            screenWidth = screenW,
            screenHeight = screenH
        )

        val pkgName = root.packageName?.toString() ?: _windowPackageFlow.value

        // Enforce App Access Manager strictly at the AccessibilityService boundary!
        if (!isForegroundAppAllowed(pkgName)) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                root.recycle()
            }
            val blocked = ScreenSnapshot(
                packageName = pkgName,
                elements = emptyList(),
                blockedByAppAccess = true,
                treeHash = "blocked:$pkgName",
                screenWidth = screenW,
                screenHeight = screenH,
                captureDurationMs = System.currentTimeMillis() - started
            )
            (application as? JarvisApplication)?.stateBus?.updateSnapshot(blocked)
            return blocked
        }

        val elements = mutableListOf<CompactUiNode>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)

        var visited = 0
        var nextId = 1

        try {
            while (queue.isNotEmpty() && visited < MAX_TRAVERSAL_NODES && elements.size < MAX_INTERACTIVE_NODES) {
                val node = queue.removeFirst()
                visited++

                val isRoot = node === root
                try {
                    if (node.isVisibleToUser && !isSensitiveField(node)) {
                        val rect = Rect()
                        node.getBoundsInScreen(rect)
                        val hasValidBounds = rect.width() > 4 && rect.height() > 4

                        val isClickable = node.isClickable || node.isLongClickable || node.isCheckable
                        val isEditable = node.isEditable
                        val isScrollable = node.isScrollable
                        val rawLabel = buildNodeLabel(node)

                        if (hasValidBounds && (isClickable || isEditable || isScrollable || rawLabel.isNotBlank())) {
                            if (rawLabel.isNotBlank() || isEditable || isScrollable) {
                                val shortClass = node.className?.toString()
                                    ?.substringAfterLast('.')
                                    ?: "View"
                                elements.add(
                                    CompactUiNode(
                                        id = nextId++,
                                        classShort = shortClass,
                                        label = rawLabel.ifBlank { shortClass },
                                        bounds = rect,
                                        clickable = isClickable,
                                        editable = isEditable,
                                        scrollable = isScrollable,
                                        checked = if (node.isCheckable) node.isChecked else null,
                                        viewId = node.viewIdResourceName?.substringAfterLast('/')
                                    )
                                )
                            }
                        }

                        val childCount = node.childCount
                        for (i in 0 until childCount) {
                            val child = node.getChild(i)
                            if (child != null) {
                                queue.add(child)
                            }
                        }
                    }
                } finally {
                    if (!isRoot && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        @Suppress("DEPRECATION")
                        node.recycle()
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error traversing accessibility node tree", e)
        } finally {
            while (queue.isNotEmpty()) {
                val leftover = queue.removeFirst()
                if (leftover !== root && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    @Suppress("DEPRECATION")
                    leftover.recycle()
                }
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                root.recycle()
            }
        }

        val hash = computeTreeHash(pkgName, elements)
        val snapshot = ScreenSnapshot(
            packageName = pkgName,
            elements = elements,
            treeHash = hash,
            screenWidth = screenW,
            screenHeight = screenH,
            captureDurationMs = (System.currentTimeMillis() - started).coerceAtLeast(1L)
        )
        (application as? JarvisApplication)?.stateBus?.updateSnapshot(snapshot)
        return snapshot
    }

    private fun computeTreeHash(pkg: String, elements: List<CompactUiNode>): String {
        var acc = pkg.hashCode().toLong()
        for (el in elements.take(35)) {
            acc = 31L * acc + el.label.hashCode()
            acc = 31L * acc + el.bounds.left + el.bounds.top
        }
        return java.lang.Long.toHexString(acc)
    }

    private fun isSensitiveField(node: AccessibilityNodeInfo): Boolean {
        if (node.isPassword) return true

        val inputType = node.inputType
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        if (inputClass == InputType.TYPE_CLASS_TEXT && (
                variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                )
        ) {
            return true
        }
        if (inputClass == InputType.TYPE_CLASS_NUMBER &&
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        ) {
            return true
        }

        val viewId = node.viewIdResourceName?.substringAfterLast('/')?.orEmpty() ?: ""
        val desc = node.contentDescription?.toString().orEmpty()
        val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString().orEmpty()
        } else {
            ""
        }
        val text = node.text?.toString().orEmpty()

        return SENSITIVE_FIELD_REGEX.containsMatchIn(viewId) ||
            SENSITIVE_FIELD_REGEX.containsMatchIn(desc) ||
            SENSITIVE_FIELD_REGEX.containsMatchIn(hint) ||
            (node.isEditable && SENSITIVE_FIELD_REGEX.containsMatchIn(text))
    }

    private fun buildNodeLabel(node: AccessibilityNodeInfo): String {
        val primary = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            node.hintText?.toString()?.trim().orEmpty()
        } else {
            ""
        }
        val combined = when {
            primary.isNotEmpty() && desc.isNotEmpty() && !desc.equals(primary, ignoreCase = true) ->
                "$primary ($desc)"
            primary.isNotEmpty() -> primary
            desc.isNotEmpty() -> desc
            hint.isNotEmpty() -> "hint:$hint"
            else -> collectDescendantText(node)
        }
        return combined.take(80)
    }

    private fun collectDescendantText(parent: AccessibilityNodeInfo, depth: Int = 0): String {
        if (depth >= 2) return ""
        val parts = mutableListOf<String>()
        for (i in 0 until minOf(parent.childCount, 6)) {
            val child = parent.getChild(i) ?: continue
            try {
                if (isSensitiveField(child)) continue
                val t = child.text?.toString()?.trim().orEmpty()
                val d = child.contentDescription?.toString()?.trim().orEmpty()
                if (t.isNotEmpty()) parts.add(t)
                else if (d.isNotEmpty()) parts.add(d)
                else {
                    val nested = collectDescendantText(child, depth + 1)
                    if (nested.isNotEmpty()) parts.add(nested)
                }
            } finally {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    @Suppress("DEPRECATION")
                    child.recycle()
                }
            }
            if (parts.size >= 3) break
        }
        return parts.joinToString(" • ")
    }

    data class ScreenshotWithMetrics(
        val bitmap: Bitmap,
        val scaleBackX: Float,
        val scaleBackY: Float
    )

    fun publishSnapshot(snapshot: ScreenSnapshot) {
        (application as? JarvisApplication)?.stateBus?.updateSnapshot(snapshot)
    }

    /**
     * Captures display screenshot downscaled to MAX 1024px along largest edge for OCR/vision.
     */
    suspend fun captureFallbackScreenshotWithMetrics(activePackage: String = "unknown"): ScreenshotWithMetrics? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        if (!isForegroundAppAllowed(activePackage)) {
            Log.i(TAG, "Skipping screenshot: $activePackage is OFF in App Access Manager")
            return null
        }
        return suspendCancellableCoroutine { cont ->
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val hardwareBuffer = screenshot.hardwareBuffer
                            try {
                                val hwBitmap = Bitmap.wrapHardwareBuffer(
                                    hardwareBuffer,
                                    screenshot.colorSpace
                                )
                                if (hwBitmap == null) {
                                    if (cont.isActive) cont.resume(null)
                                    return
                                }
                                val origW = hwBitmap.width.coerceAtLeast(1)
                                val origH = hwBitmap.height.coerceAtLeast(1)
                                val maxDim = 1024
                                val largest = maxOf(origW, origH)
                                val scale = if (largest > maxDim) {
                                    maxDim.toFloat() / largest.toFloat()
                                } else {
                                    1f
                                }
                                val targetW = (origW * scale).toInt().coerceAtLeast(1)
                                val targetH = (origH * scale).toInt().coerceAtLeast(1)
                                val soft = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                                hwBitmap.recycle()
                                val scaled = if (scale < 0.99f && soft != null) {
                                    val s = Bitmap.createScaledBitmap(soft, targetW, targetH, true)
                                    soft.recycle()
                                    s
                                } else {
                                    soft
                                }
                                if (scaled != null && cont.isActive) {
                                    cont.resume(
                                        ScreenshotWithMetrics(
                                            bitmap = scaled,
                                            scaleBackX = origW.toFloat() / scaled.width.toFloat(),
                                            scaleBackY = origH.toFloat() / scaled.height.toFloat()
                                        )
                                    )
                                } else {
                                    scaled?.recycle()
                                    if (cont.isActive) cont.resume(null)
                                }
                            } catch (e: Exception) {
                                Log.e(TAG, "Screenshot conversion failed", e)
                                if (cont.isActive) cont.resume(null)
                            } finally {
                                hardwareBuffer.close()
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            Log.w(TAG, "takeScreenshot failed with errorCode=$errorCode")
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                )
            } catch (e: Exception) {
                Log.e(TAG, "takeScreenshot threw exception", e)
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    suspend fun tapAtCoordinates(x: Int, y: Int, longPress: Boolean = false): Boolean =
        withContext(Dispatchers.Main) {
            dispatchTap(x.toFloat().coerceAtLeast(1f), y.toFloat().coerceAtLeast(1f), if (longPress) 650L else 55L)
        }

    suspend fun executeAction(
        planned: JarvisPlannedAction,
        snapshot: ScreenSnapshot,
        appRepo: AppPackageRepository
    ): ActionExecutionResult = withContext(Dispatchers.Main) {
        try {
            if (snapshot.blockedByAppAccess && planned.action !in setOf(
                    JarvisActionType.HOME,
                    JarvisActionType.BACK,
                    JarvisActionType.OPEN_APP
                )
            ) {
                return@withContext ActionExecutionResult(
                    planned,
                    false,
                    "Blocked: ${snapshot.packageName} is toggled OFF in App Access Manager."
                )
            }

            when (planned.action) {
                JarvisActionType.OPEN_APP -> {
                    val prevPkg = _windowPackageFlow.value
                    val query = planned.target.ifBlank { planned.text }
                    val (ok, msg) = appRepo.launchApp(query)
                    if (ok) {
                        awaitWindowChange(expectedPackageOrLabel = query, previousPkg = prevPkg, timeoutMs = 3000L)
                    }
                    ActionExecutionResult(planned, ok, msg)
                }

                JarvisActionType.WAIT_FOR -> {
                    val ms = planned.text.toLongOrNull()?.coerceIn(400L, 6000L) ?: 3000L
                    val target = planned.target.trim()
                    val matched = awaitWindowChange(expectedPackageOrLabel = target, timeoutMs = ms)
                    ActionExecutionResult(planned, true, if (matched) "Window active ($target)" else "Waited for $target")
                }

                JarvisActionType.SEARCH -> performUniversalSearch(planned, snapshot)

                JarvisActionType.TAP_TEXT, JarvisActionType.CLICK -> performClick(planned, snapshot, longPress = false)

                JarvisActionType.LONG_CLICK -> performClick(planned, snapshot, longPress = true)

                JarvisActionType.SELECT_RESULT -> performSelectOrdinal(planned, snapshot)

                JarvisActionType.CONFIRM -> performConfirm(planned, snapshot)

                JarvisActionType.BACK -> {
                    val ok = performGlobalAction(GLOBAL_ACTION_BACK)
                    ActionExecutionResult(planned, ok, if (ok) "Navigated back" else "Back action failed")
                }

                JarvisActionType.HOME -> {
                    val ok = performGlobalAction(GLOBAL_ACTION_HOME)
                    ActionExecutionResult(planned, ok, if (ok) "Returned home" else "Home action failed")
                }

                JarvisActionType.RECENT_APPS -> {
                    val ok = performGlobalAction(GLOBAL_ACTION_RECENTS)
                    ActionExecutionResult(planned, ok, if (ok) "Opened recent apps" else "Recents failed")
                }

                JarvisActionType.OPEN_NOTIFICATIONS -> {
                    val ok = performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                    ActionExecutionResult(planned, ok, if (ok) "Opened notifications" else "Notifications failed")
                }

                JarvisActionType.OPEN_QUICK_SETTINGS -> {
                    val ok = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                    ActionExecutionResult(planned, ok, if (ok) "Opened quick settings" else "Quick settings failed")
                }

                JarvisActionType.TAKE_SCREENSHOT -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val ok = performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
                        ActionExecutionResult(planned, ok, if (ok) "Captured screenshot" else "Screenshot failed")
                    } else {
                        ActionExecutionResult(planned, false, "Screenshot requires Android 9+")
                    }
                }

                JarvisActionType.LOCK_SCREEN -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val ok = performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                        ActionExecutionResult(planned, ok, if (ok) "Locked screen" else "Lock screen failed")
                    } else {
                        ActionExecutionResult(planned, false, "Lock screen requires Android 9+")
                    }
                }

                JarvisActionType.READ_SCREEN -> {
                    val summary = when {
                        snapshot.blockedByAppAccess -> "Screen reading blocked for ${snapshot.packageName} by App Access Manager."
                        snapshot.elements.isEmpty() -> "The screen appears empty or unreadable."
                        else -> {
                            val items = snapshot.elements.take(8).joinToString(", ") { it.label }
                            "On ${snapshot.packageName.substringAfterLast('.')}, I see: $items"
                        }
                    }
                    ActionExecutionResult(planned, !snapshot.blockedByAppAccess, summary)
                }

                JarvisActionType.WAIT -> {
                    val ms = planned.text.toLongOrNull()?.coerceIn(300L, 4000L) ?: 1000L
                    delay(ms)
                    ActionExecutionResult(planned, true, "Waited ${ms}ms")
                }

                JarvisActionType.TYPE -> performType(planned, snapshot)

                JarvisActionType.SCROLL -> performScroll(planned, snapshot)

                else -> ActionExecutionResult(
                    planned,
                    false,
                    "Action ${planned.action.wireName} is handled by DeviceActionExecutor"
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "executeAction failed", e)
            ActionExecutionResult(planned, false, "Accessibility error: ${e.localizedMessage}")
        }
    }

    /**
     * Universal in-app Search step:
     * 1) Locate an existing editable search bar, or tap search/explore icon and wait for search field.
     * 2) Focus & type query via ACTION_SET_TEXT.
     * 3) Submit via ACTION_IME_ENTER (API 30+) or tapping top search suggestion / Go button.
     */
    private suspend fun performUniversalSearch(
        planned: JarvisPlannedAction,
        initialSnapshot: ScreenSnapshot
    ): ActionExecutionResult {
        val query = planned.text.ifBlank { planned.target }.trim()
        if (query.isBlank()) {
            return ActionExecutionResult(planned, false, "Search query is empty")
        }

        val uiKnowledge = (application as? JarvisApplication)?.appUiKnowledgeRepo
        var workingSnap = initialSnapshot
        val rememberedBar = uiKnowledge?.findFeature(workingSnap.packageName, AppUiKnowledgeRepository.FEATURE_SEARCH_BAR)
        var editableNode = workingSnap.elements.firstOrNull { el ->
            el.editable && rememberedBar != null && (
                (!rememberedBar.viewId.isBlank() && el.viewId.equals(rememberedBar.viewId, true)) ||
                    el.label.equals(rememberedBar.targetLabel, true)
                )
        } ?: workingSnap.elements.firstOrNull {
            it.editable && (it.label.contains("search", true) || (it.viewId?.contains("search", true) == true))
        } ?: workingSnap.elements.firstOrNull { it.editable }

        if (editableNode == null) {
            val rememberedIcon = uiKnowledge?.findFeature(workingSnap.packageName, AppUiKnowledgeRepository.FEATURE_SEARCH_ICON)
            val iconNodeFromMemory = rememberedIcon?.let { mem ->
                workingSnap.elements.firstOrNull { el ->
                    (!mem.viewId.isBlank() && el.viewId.equals(mem.viewId, true)) ||
                        (mem.targetLabel.isNotBlank() && el.label.equals(mem.targetLabel, true))
                }
            }
            val searchMatch = if (iconNodeFromMemory != null) {
                com.example.ai.TargetMatchResult(
                    action = "tap",
                    x = iconNodeFromMemory.bounds.centerX(),
                    y = iconNodeFromMemory.bounds.centerY(),
                    confidence = 0.96f,
                    matchedNode = iconNodeFromMemory,
                    candidates = emptyList(),
                    layerUsed = "AppUiKnowledge Memory"
                )
            } else {
                SmartScreenAnalyser.findTarget("search", workingSnap)
                    ?: SmartScreenAnalyser.findTarget("explore", workingSnap)
                    ?: SmartScreenAnalyser.findTarget("find", workingSnap)
            }

            if (searchMatch != null && searchMatch.confidence >= 0.45f) {
                tapAtCoordinates(searchMatch.x, searchMatch.y)
                searchMatch.matchedNode?.let { iconNode ->
                    uiKnowledge?.recordNodeHit(
                        packageName = workingSnap.packageName,
                        featureKey = AppUiKnowledgeRepository.FEATURE_SEARCH_ICON,
                        node = iconNode,
                        layoutHint = "search_icon_trigger"
                    )
                }
                delay(650L)
                workingSnap = captureCompactScreen()
                editableNode = workingSnap.elements.firstOrNull { it.editable }
            } else if (rememberedIcon != null && rememberedIcon.centerX > 0 && rememberedIcon.centerY > 0) {
                tapAtCoordinates(rememberedIcon.centerX, rememberedIcon.centerY)
                delay(650L)
                workingSnap = captureCompactScreen()
                editableNode = workingSnap.elements.firstOrNull { it.editable }
            }
        }

        if (editableNode == null) {
            return ActionExecutionResult(planned, false, "Could not open search input inside ${workingSnap.packageName}")
        }

        uiKnowledge?.recordNodeHit(
            packageName = workingSnap.packageName,
            featureKey = AppUiKnowledgeRepository.FEATURE_SEARCH_BAR,
            node = editableNode,
            layoutHint = "search_input_box"
        )

        val typeResult = performType(
            JarvisPlannedAction(JarvisActionType.TYPE, target = "#${editableNode.id}", text = query),
            workingSnap
        )
        if (!typeResult.success) return typeResult

        delay(450L)
        val root = rootInActiveWindow
        val focused = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: editableNode.let { root?.let { r -> findLiveNodeMatching(r, it) } }
        var submitted = false
        if (focused != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            submitted = focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        }
        if (focused != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            @Suppress("DEPRECATION")
            focused.recycle()
        }
        if (root != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            @Suppress("DEPRECATION")
            root.recycle()
        }

        if (!submitted) {
            delay(400L)
            val updated = captureCompactScreen()
            val suggestion = SmartScreenAnalyser.findTarget(query, updated)
                ?.takeIf { it.matchedNode?.editable != true && it.confidence >= 0.65f }
            if (suggestion != null) {
                tapAtCoordinates(suggestion.x, suggestion.y)
            }
        }
        delay(500L)
        return ActionExecutionResult(planned, true, "Searched \"$query\" inside app")
    }

    private suspend fun performSelectOrdinal(
        planned: JarvisPlannedAction,
        snapshot: ScreenSnapshot
    ): ActionExecutionResult {
        val ordArg = planned.target.ifBlank { planned.text }
        val targetMatch = SmartScreenAnalyser.selectOrdinalCandidate(ordArg, snapshot)
            ?: return ActionExecutionResult(planned, false, "Could not locate result item \"${planned.target}\"")
        val ok = tapAtCoordinates(targetMatch.x, targetMatch.y)
        if (ok && (ordArg == "1" || ordArg.equals("first", true))) {
            val matchedNode = snapshot.elements.firstOrNull { it.id == targetMatch.nodeId }
            if (matchedNode != null) {
                (application as? JarvisApplication)?.appUiKnowledgeRepo?.recordNodeHit(
                    packageName = snapshot.packageName,
                    featureKey = AppUiKnowledgeRepository.FEATURE_FIRST_RESULT,
                    node = matchedNode,
                    layoutHint = "ordinal_1"
                )
            }
        }
        return ActionExecutionResult(
            planned,
            ok,
            if (ok) "Selected ${targetMatch.label}" else "Failed to tap ${targetMatch.label}"
        )
    }

    private suspend fun performConfirm(
        planned: JarvisPlannedAction,
        snapshot: ScreenSnapshot
    ): ActionExecutionResult {
        val target = planned.target.ifBlank { "send" }
        val match = SmartScreenAnalyser.findTarget(target, snapshot)
            ?: SmartScreenAnalyser.findTarget("post", snapshot)
            ?: SmartScreenAnalyser.findTarget("confirm", snapshot)
            ?: SmartScreenAnalyser.findTarget("ok", snapshot)
            ?: return ActionExecutionResult(planned, false, "Confirm/send button not visible on screen")
        val ok = tapAtCoordinates(match.x, match.y)
        if (ok) {
            match.matchedNode?.let { node ->
                (application as? JarvisApplication)?.appUiKnowledgeRepo?.recordNodeHit(
                    packageName = snapshot.packageName,
                    featureKey = AppUiKnowledgeRepository.FEATURE_SEND_BUTTON,
                    node = node,
                    layoutHint = "confirm_button"
                )
            }
        }
        return ActionExecutionResult(
            planned,
            ok,
            if (ok) "Confirmed (${match.matchedNode?.label ?: target})" else "Failed to tap confirm button"
        )
    }

    private suspend fun performClick(
        planned: JarvisPlannedAction,
        snapshot: ScreenSnapshot,
        longPress: Boolean
    ): ActionExecutionResult {
        val resolvedById = resolveCompactNode(planned.target, snapshot)
        val targetNode = resolvedById
            ?: SmartScreenAnalyser.findTarget(planned.target, snapshot)?.matchedNode
            ?: return ActionExecutionResult(planned, false, "Element \"${planned.target}\" not found")

        val liveRoot = rootInActiveWindow
        val liveMatch = liveRoot?.let { findLiveNodeMatching(it, targetNode) }
        var clickedByNode = false
        val nodeAction = if (longPress) {
            AccessibilityNodeInfo.ACTION_LONG_CLICK
        } else {
            AccessibilityNodeInfo.ACTION_CLICK
        }
        if (liveMatch != null) {
            clickedByNode = liveMatch.performAction(nodeAction)
            if (!clickedByNode) {
                var parent = liveMatch.parent
                while (parent != null && !clickedByNode) {
                    if (parent.isClickable || (longPress && parent.isLongClickable)) {
                        clickedByNode = parent.performAction(nodeAction)
                    }
                    val nextParent = parent.parent
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        @Suppress("DEPRECATION")
                        parent.recycle()
                    }
                    parent = nextParent
                }
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                liveMatch.recycle()
            }
        }
        if (liveRoot != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            @Suppress("DEPRECATION")
            liveRoot.recycle()
        }

        if (clickedByNode) {
            val verb = if (longPress) "Long-pressed" else "Clicked"
            return ActionExecutionResult(planned, true, "$verb \"${targetNode.label}\"")
        }

        val cx = targetNode.bounds.centerX().toFloat().coerceAtLeast(1f)
        val cy = targetNode.bounds.centerY().toFloat().coerceAtLeast(1f)
        val gestureOk = dispatchTap(cx, cy, durationMs = if (longPress) 650L else 55L)
        return ActionExecutionResult(
            planned,
            gestureOk,
            if (gestureOk) "Tapped \"${targetNode.label}\" at (${cx.toInt()},${cy.toInt()})"
            else "Failed to tap \"${targetNode.label}\""
        )
    }

    private suspend fun performType(
        planned: JarvisPlannedAction,
        snapshot: ScreenSnapshot
    ): ActionExecutionResult {
        val textToType = planned.text
        val targetNode = if (planned.target.isNotBlank()) {
            resolveCompactNode(planned.target, snapshot)
                ?: snapshot.elements.firstOrNull { it.editable }
        } else {
            snapshot.elements.firstOrNull { it.editable }
        }

        val liveRoot = rootInActiveWindow
        val editableNode = when {
            liveRoot == null -> null
            targetNode != null -> findLiveNodeMatching(liveRoot, targetNode)
            else -> liveRoot.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        }

        if (editableNode != null) {
            if (isSensitiveField(editableNode)) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    @Suppress("DEPRECATION")
                    editableNode.recycle()
                    @Suppress("DEPRECATION")
                    liveRoot?.recycle()
                }
                return ActionExecutionResult(planned, false, "Refused to type into protected password/OTP/card field.")
            }
            if (targetNode != null) {
                dispatchTap(
                    targetNode.bounds.centerX().toFloat().coerceAtLeast(1f),
                    targetNode.bounds.centerY().toFloat().coerceAtLeast(1f)
                )
                delay(180L)
            }
            editableNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, textToType)
            }
            val ok = editableNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                editableNode.recycle()
                @Suppress("DEPRECATION")
                liveRoot?.recycle()
            }
            return ActionExecutionResult(
                planned,
                ok,
                if (ok) "Typed \"$textToType\"" else "Failed to set text on target field"
            )
        }

        if (liveRoot != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            @Suppress("DEPRECATION")
            liveRoot.recycle()
        }
        return ActionExecutionResult(planned, false, "No editable field found to type \"$textToType\"")
    }

    private suspend fun performScroll(
        planned: JarvisPlannedAction,
        snapshot: ScreenSnapshot
    ): ActionExecutionResult {
        val direction = planned.target.lowercase().ifBlank { "down" }
        val scrollableNode = resolveCompactNode(planned.target, snapshot)
            ?: snapshot.elements.firstOrNull { it.scrollable }

        if (scrollableNode != null) {
            val liveRoot = rootInActiveWindow
            val liveMatch = liveRoot?.let { findLiveNodeMatching(it, scrollableNode) }
            if (liveMatch != null) {
                val action = if (direction == "up" || direction == "left") {
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                } else {
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                }
                val ok = liveMatch.performAction(action)
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    @Suppress("DEPRECATION")
                    liveMatch.recycle()
                    @Suppress("DEPRECATION")
                    liveRoot.recycle()
                }
                if (ok) {
                    return ActionExecutionResult(planned, true, "Scrolled $direction")
                }
            } else if (liveRoot != null && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                liveRoot.recycle()
            }
        }

        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val (startX, startY, endX, endY) = when (direction) {
            "up" -> listOf(w * 0.5f, h * 0.30f, w * 0.5f, h * 0.72f)
            "left" -> listOf(w * 0.25f, h * 0.5f, w * 0.80f, h * 0.5f)
            "right" -> listOf(w * 0.80f, h * 0.5f, w * 0.25f, h * 0.5f)
            else -> listOf(w * 0.5f, h * 0.72f, w * 0.5f, h * 0.30f)
        }
        val ok = dispatchSwipe(startX, startY, endX, endY)
        return ActionExecutionResult(
            planned,
            ok,
            if (ok) "Swiped $direction" else "Scroll gesture failed"
        )
    }

    private fun resolveCompactNode(target: String, snapshot: ScreenSnapshot): CompactUiNode? {
        val cleaned = target.trim()
        if (cleaned.isEmpty()) return null
        val numericId = cleaned.removePrefix("#").toIntOrNull()
        if (numericId != null) {
            snapshot.elements.firstOrNull { it.id == numericId }?.let { return it }
        }
        return snapshot.elements.firstOrNull { it.label.equals(cleaned, ignoreCase = true) }
            ?: snapshot.elements.firstOrNull { it.label.contains(cleaned, ignoreCase = true) }
            ?: snapshot.elements.firstOrNull { it.viewId?.equals(cleaned, ignoreCase = true) == true }
    }

    private fun findLiveNodeMatching(
        root: AccessibilityNodeInfo,
        target: CompactUiNode
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        val rect = Rect()

        while (queue.isNotEmpty() && visited < MAX_TRAVERSAL_NODES) {
            val current = queue.removeFirst()
            visited++
            current.getBoundsInScreen(rect)
            val boundsMatch = kotlin.math.abs(rect.left - target.bounds.left) <= 6 &&
                kotlin.math.abs(rect.top - target.bounds.top) <= 6 &&
                kotlin.math.abs(rect.right - target.bounds.right) <= 6 &&
                kotlin.math.abs(rect.bottom - target.bounds.bottom) <= 6

            if (boundsMatch) {
                while (queue.isNotEmpty()) {
                    val left = queue.removeFirst()
                    if (left !== root && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        @Suppress("DEPRECATION")
                        left.recycle()
                    }
                }
                return current
            }

            for (i in 0 until current.childCount) {
                current.getChild(i)?.let { queue.add(it) }
            }
            if (current !== root && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                current.recycle()
            }
        }
        return null
    }

    private suspend fun dispatchTap(x: Float, y: Float, durationMs: Long = 55L): Boolean =
        suspendCancellableCoroutine { cont ->
            val path = Path().apply { moveTo(x, y) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!dispatched && cont.isActive) {
                cont.resume(false)
            }
        }

    private suspend fun dispatchSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float
    ): Boolean = suspendCancellableCoroutine { cont ->
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 280L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            },
            null
        )
        if (!dispatched && cont.isActive) {
            cont.resume(false)
        }
    }
}
