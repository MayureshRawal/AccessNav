package com.mayureshraval.accessnav.ui

import android.app.Dialog
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.mayureshraval.accessnav.util.Prefs
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/** Sizing is in the current window coordinates only; never feeds into a saved layer. */
internal object LaunchDockSizing {
    const val MIN_FRACTION = .20f
    const val MAX_FRACTION = .68f
    const val DEFAULT_FRACTION = .51f
    fun availableHeight(windowHeight: Int, topInset: Int, bottomInset: Int, toolbarHeight: Int, gripHeight: Int, footerHeight: Int): Int =
        (windowHeight - topInset - bottomInset - toolbarHeight - gripHeight - footerHeight).coerceAtLeast(0)

    fun bodyHeight(available: Int, fraction: Float, minPreview: Int): Int {
        val space = available.coerceAtLeast(0)
        val reserve = minPreview.coerceAtLeast(0).coerceAtMost(space / 2)
        return (space * fraction.coerceIn(MIN_FRACTION, MAX_FRACTION)).roundToInt().coerceIn(0, space - reserve)
    }
}

/** The launch artwork and inspector are siblings, not a dimmed popup over the artwork. */
internal class LaunchCanvasInspector(private val host: MainActivity, private val prefs: Prefs, private val ui: Ui) {
    private lateinit var canvas: LaunchCanvasEditor
    private lateinit var dialog: Dialog
    private lateinit var root: LinearLayout
    private lateinit var toolbar: LinearLayout
    private lateinit var grip: LinearLayout
    private lateinit var gripTitle: TextView
    private lateinit var footer: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var body: LinearLayout
    private lateinit var chips: LinearLayout
    private lateinit var shortcuts: LinearLayout
    private lateinit var toolsBtn: TextView
    private var labelField: EditText? = null
    private var ready = false
    private var open = true
    private var expanded = true
    private var fraction = LaunchDockSizing.DEFAULT_FRACTION
    private var nudgeStep = 20
    private var fontLayer: String? = null
    private var lastLayer: String? = null
    private var requestedKind: CanvasItemKind? = null
    private val closed = linkedSetOf<String>()
    private val openColors = linkedSetOf<String>()
    private val sectionHeaders = linkedMapOf<String, View>()
    private val dirKeys = listOf("right", "left", "down", "up")
    private val dirLabels = listOf("Left → Right", "Right → Left", "Top ↓ Bottom", "Bottom ↑ Top")
    private fun dp(n: Int) = ui.dp(n)
    private fun vertical() = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private fun horizontal() = LinearLayout(host).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    fun show(anchor: String? = null) {
        canvas = LaunchCanvasEditor(host, prefs,
            onSelectionChanged = {
                if (ready) {
                    val changedLayer = lastLayer != canvas.selectedItem()?.id
                    if (changedLayer) {
                        openColors.clear()
                        closed.clear()
                        setExpanded(true)
                    }
                    rebuild(!changedLayer)
                }
            },
            onItemDoubleTapped = {
                if (ready) {
                    setExpanded(true)
                    closed.remove("Text"); rebuild(false)
                    val field = labelField
                    if (field != null) {
                        field.requestFocus()
                        field.post {
                            field.requestRectangleOnScreen(Rect(0, 0, field.width, field.height), true)
                            (host.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                                .showSoftInput(field, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
                        }
                    }
                }
            })
        val key = anchor.orEmpty().substringBefore('|').lowercase(Locale.ROOT)
        val forButton = listOf("btn bg", "button background", "fill style", "direction", "duration", "fill start color", "fill end color", "preview fill", "theme fill colors").any { key == it }
        val forImage = key == "image fit" || key == "replace image"
        val forText = key in listOf("edit element text", "font", "color", "text size", "spacing", "bold", "italic", "uppercase", "underline", "text align", "text texture", "text effect", "import font ttf / otf")
        requestedKind = when { forButton -> CanvasItemKind.BUTTON; forImage -> CanvasItemKind.IMAGE; forText -> CanvasItemKind.TEXT; else -> null }
        val idx = canvas.items.indexOfFirst { (forButton && it.kind == CanvasItemKind.BUTTON) || (forImage && it.kind == CanvasItemKind.IMAGE) || (forText && it.kind != CanvasItemKind.IMAGE) }
        if (idx >= 0) canvas.selectedIndex = idx
        host.onLaunchCustomFontImported = { path ->
            if (open && canvas.selectedItem()?.id == fontLayer) {
                canvas.updateSelected { it.copy(font = "custom", customFontPath = path) }
                rebuild()
            }
        }

        root = vertical().apply {
            setBackgroundColor(Palette.BG)
            isFocusableInTouchMode = true
            clipChildren = true
        }
        toolsBtn = chip("Hide tools") { setExpanded(!expanded) }
        toolbar = horizontal().apply {
            setPadding(dp(8), dp(4), dp(8), dp(4))
            addView(ui.text("Launch Canvas Studio", 16f, Palette.TEXT, Ui.Weight.BOLD), LinearLayout.LayoutParams(0, -2, 1f))
            addView(toolsBtn)
            addView(chip("Done", true) { hideKeyboard(); canvas.commit(); dialog.dismiss() }.apply { minHeight = dp(48) },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
        }
        root.addView(toolbar, LinearLayout.LayoutParams(-1, -2))
        root.addView(canvas, LinearLayout.LayoutParams(-1, 0, 1f))

        gripTitle = ui.text("", 12f, Palette.TEXT_SOFT, Ui.Weight.BOLD)
        grip = vertical().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            background = ui.cardSurface(Palette.SHEET, 18, Palette.BORDER)
            setPadding(dp(12), dp(5), dp(12), dp(6))
            addView(View(host).apply { background = ui.rounded(Palette.MUTED, 4) }, LinearLayout.LayoutParams(dp(42), dp(4)))
            addView(gripTitle, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) })
            isClickable = true; isFocusable = true
            contentDescription = "Drag to resize inspector, tap to collapse or expand"
            setOnClickListener { setExpanded(!expanded) }
        }
        var downY = 0f
        var downHeight = 0
        var dragging = false
        @Suppress("ClickableViewAccessibility")
        grip.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downY = event.rawY; downHeight = if (expanded) scroll.height else 0; dragging = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val dy = downY - event.rawY
                    if (kotlin.math.abs(dy) > dp(8)) dragging = true
                    if (dragging) {
                        val space = availableHeight()
                        if (space > 0) {
                            val desired = downHeight + dy
                            if (desired < dp(38)) setExpanded(false)
                            else {
                                fraction = (desired / space).coerceIn(LaunchDockSizing.MIN_FRACTION, LaunchDockSizing.MAX_FRACTION)
                                setExpanded(true)
                            }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> { if (!dragging) v.performClick(); true }
                MotionEvent.ACTION_CANCEL -> true
                else -> true
            }
        }
        root.addView(grip, LinearLayout.LayoutParams(-1, -2))

        chips = horizontal()
        shortcuts = horizontal()
        body = vertical().apply { setPadding(dp(10), dp(6), dp(10), dp(12)) }
        body.addView(hscroll(chips))
        body.addView(hscroll(shortcuts), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(4) })
        scroll = ScrollView(host).apply {
            isFillViewport = false
            background = ui.cardSurface(Palette.SHEET, 14, Palette.BORDER)
            addView(body, ViewGroup.LayoutParams(-1, -2))
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0))
        footer = horizontal().apply {
            setPadding(dp(6), dp(4), dp(6), dp(5))
            background = ui.cardSurface(Palette.SHEET, 12, Palette.BORDER)
            addView(chip("Cancel edit") { hideKeyboard(); canvas.cancelSelection(); setExpanded(false) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(chip("Apply edit", true) { hideKeyboard(); canvas.applySelection(); setExpanded(false) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(4) })
            addView(chip("Undo") { hideKeyboard(); canvas.undoSelection() }, LinearLayout.LayoutParams(0, -2, .7f).apply { marginStart = dp(4) })
            addView(chip("Discard all", danger = true) { hideKeyboard(); dialog.dismiss() }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(4) })
        }
        root.addView(footer, LinearLayout.LayoutParams(-1, -2))
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> resizeDock() }
        // This is a separate full-screen Dialog window. On Android 15+, its content
        // extends behind system bars even when FLAG_FULLSCREEN is cleared. Own all
        // insets here so the Done button and footer never overlap system touch areas.
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener { view, insets ->
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or
                    WindowInsets.Type.ime() or WindowInsets.Type.mandatorySystemGestures())
                if (view.paddingLeft != safe.left || view.paddingTop != safe.top ||
                    view.paddingRight != safe.right || view.paddingBottom != safe.bottom) {
                    view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                    // Padding can change without the root's outer bounds changing.
                    view.post { if (open) resizeDock() }
                }
                WindowInsets.CONSUMED
            }
        }

        dialog = Dialog(host, android.R.style.Theme_Material_NoActionBar).apply {
            setContentView(root)
            setOnDismissListener {
                open = false
                host.onLaunchCustomFontImported = null
            }
            window?.apply {
                setBackgroundDrawable(ColorDrawable(Palette.BG))
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND or WindowManager.LayoutParams.FLAG_FULLSCREEN)
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
                statusBarColor = Palette.BG
                navigationBarColor = Palette.BG
                val light = Color.luminance(Palette.BG) > .5f
                if (Build.VERSION.SDK_INT >= 30) {
                    setDecorFitsSystemWindows(false)
                    val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                    insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask)
                } else {
                    // API 29 retains the framework's normal fitted dialog content.
                    decorView.systemUiVisibility = if (light) View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or
                        View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
                }
            }
        }
        ready = true
        rebuild(false)
        root.requestFocus()
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        root.requestApplyInsets()
        root.post {
            resizeDock()
            SettingsSearchFocus.reveal(root, anchor)
        }
    }

    private fun availableHeight(): Int = LaunchDockSizing.availableHeight(root.height, root.paddingTop,
        root.paddingBottom, toolbar.height, grip.height, footer.height)
    private fun resizeDock() {
        val target = if (expanded) LaunchDockSizing.bodyHeight(availableHeight(), fraction, dp(120)) else 0
        if (scroll.layoutParams.height != target) {
            scroll.layoutParams.height = target
            scroll.requestLayout()
        }
    }
    private fun setExpanded(value: Boolean) {
        if (!value) hideKeyboard()
        expanded = value
        scroll.visibility = if (value) View.VISIBLE else View.GONE
        toolsBtn.text = if (value) "Hide tools" else "Show tools"
        toolsBtn.contentDescription = toolsBtn.text
        updateGrip()
        resizeDock()
    }
    private fun updateGrip() {
        val name = canvas.selectedItem()?.shortLabel(canvas.selectedIndex) ?: "No layer selected"
        gripTitle.text = "$name • " + if (expanded) "Drag to resize  ⌄" else "Tap or drag up to edit  ⌃"
    }
    private fun hideKeyboard() {
        root.findFocus()?.let { v ->
            (host.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .hideSoftInputFromWindow(v.windowToken, 0)
            v.clearFocus()
        }
        root.requestFocus()
    }
    private fun chip(label: String, active: Boolean = false, danger: Boolean = false, action: () -> Unit): TextView =
        ui.text(label, 12f, if (active) Palette.ON_ACCENT else if (danger) Palette.DANGER else Palette.TEXT, Ui.Weight.BOLD).apply {
            gravity = Gravity.CENTER
            background = ui.pressable(if (active) Palette.ACCENT else if (danger) Palette.DANGER_BG else Palette.INSET,
                12, if (active) Palette.ACCENT else if (danger) Palette.DANGER_BORDER else Palette.INPUT_BORDER)
            setPadding(dp(9), dp(6), dp(9), dp(6))
            minHeight = dp(42)
            isClickable = true; isFocusable = true
            contentDescription = label
            isSelected = active
            setOnClickListener { action() }
        }
    private fun hscroll(row: LinearLayout) = HorizontalScrollView(host).apply {
        isHorizontalScrollBarEnabled = false
        addView(row, ViewGroup.LayoutParams(-2, -2))
    }
    private fun line(parent: LinearLayout, vararg views: View) {
        val row = horizontal()
        views.forEachIndexed { i, view ->
            row.addView(view, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = dp(5) })
        }
        parent.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(3) })
    }
    private fun addText(parent: LinearLayout, text: String, emphasis: Boolean = false) {
        parent.addView(ui.text(text, 12f, if (emphasis) Palette.TEXT else Palette.MUTED, if (emphasis) Ui.Weight.BOLD else Ui.Weight.REGULAR))
    }
    private fun section(title: String, build: (LinearLayout) -> Unit) {
        val box = vertical().apply {
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = ui.cardSurface(Palette.SURFACE, 16, Palette.BORDER)
        }
        val content = vertical()
        val head = horizontal().apply {
            addView(ui.text(title, 14f, Palette.TEXT, Ui.Weight.BOLD), LinearLayout.LayoutParams(0, -2, 1f))
            addView(ui.text(if (title in closed) "⌃" else "⌄", 16f, Palette.ACCENT_SOFT))
            setPadding(0, dp(4), 0, dp(6))
            isClickable = true; isFocusable = true
        }
        head.setOnClickListener {
            if (!closed.add(title)) closed.remove(title)
            rebuild()
        }
        box.addView(head)
        if (title !in closed) { build(content); box.addView(content) }
        sectionHeaders[title] = head
        body.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
    }
    private fun refreshChips() {
        chips.removeAllViews()
        canvas.items.forEachIndexed { index, item ->
            val prefix = (if (!item.visible) "Hidden · " else "") + (if (item.locked) "🔒 " else "") +
                (if (item.groupName.isNotBlank()) "${item.groupName} · " else "")
            val v = chip(prefix + item.shortLabel(index), index == canvas.selectedIndex) { hideKeyboard(); canvas.selectedIndex = index; setExpanded(true) }
            chips.addView(v, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(5) })
        }
        updateGrip()
    }
    private fun rebuild(preserveScroll: Boolean = true) {
        if (!ready || !open) return
        val position = if (preserveScroll) scroll.scrollY else 0
        lastLayer = canvas.selectedItem()?.id
        refreshChips()
        labelField = null
        if (body.childCount > 2) body.removeViews(2, body.childCount - 2)
        shortcuts.removeAllViews(); sectionHeaders.clear()
        section("Layers") { panel -> layers(panel) }
        val item = canvas.selectedItem()
        if (item != null) {
            section("Layout") { panel -> layoutControls(panel, item) }
            if (item.kind != CanvasItemKind.IMAGE) section("Text") { panel -> textControls(panel, item) }
            if (item.kind == CanvasItemKind.IMAGE) section("Image") { panel -> imageControls(panel, item) }
            section("Surface") { panel -> surfaceControls(panel, item) }
            section("Shadow settings") { panel -> shadowControls(panel, item) }
            if (item.kind == CanvasItemKind.BUTTON) section("Button fill animation") { panel -> fillControls(panel, item) }
        } else addText(body, "Add a text, button or image layer to reveal its editing controls.")
        if (requestedKind == CanvasItemKind.BUTTON && item?.kind != CanvasItemKind.BUTTON) section("Button fill animation") { panel ->
            addText(panel, "Select an existing button or add a button from Layers.")
        }
        if (requestedKind == CanvasItemKind.IMAGE && item?.kind != CanvasItemKind.IMAGE) section("Image") { panel ->
            addText(panel, "Select an existing image or add one from Layers.")
        }
        if (requestedKind == CanvasItemKind.TEXT && (item == null || item.kind == CanvasItemKind.IMAGE)) section("Text") { panel ->
            addText(panel, "Select a text or button layer, or add one from Layers.")
        }
        section("Launch animation") { panel ->
            addText(panel, "Entrance animation controls text only; separate from button fill.")
            options(panel, "Anim", listOf("Fade", "Pulse", "Slide up", "Slide down", "None"), listOf("fade", "pulse", "slide_up", "slide_down", "none").indexOf(canvas.entranceAnimation)) {
                canvas.changeEntranceAnimation(listOf("fade", "pulse", "slide_up", "slide_down", "none")[it])
            }
        }
        sectionHeaders.forEach { (title, view) ->
            shortcuts.addView(chip("Jump: $title") {
                if (title in closed) { closed.remove(title); rebuild() }
                val destination = sectionHeaders[title] ?: view
                destination.post { destination.requestRectangleOnScreen(Rect(0, 0, destination.width, destination.height), true) }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(4) })
        }
        scroll.post { scroll.scrollTo(0, position) }
    }
    private fun slider(parent: LinearLayout, label: String, minimum: Int, maximum: Int, initial: Int,
                       format: (Int) -> String = { it.toString() }, onStop: (() -> Unit)? = null, update: (Int) -> Unit): SeekBar {
        val value = ui.text(format(initial), 12f, Palette.ACCENT_SOFT, Ui.Weight.BOLD)
        parent.addView(horizontal().apply {
            addView(ui.text(label, 12.5f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM), LinearLayout.LayoutParams(0, -2, 1f))
            addView(value)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        return SeekBar(host).apply {
            ui.styleSlider(this)
            this.max = (maximum - minimum).coerceAtLeast(1)
            isEnabled = maximum > minimum
            progress = (initial - minimum).coerceIn(0, this.max)
            contentDescription = label
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = (p + minimum).coerceAtMost(maximum)
                    value.text = format(v)
                    if (fromUser) update(v)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                override fun onStopTrackingTouch(sb: SeekBar?) { onStop?.invoke() }
            })
            parent.addView(this, LinearLayout.LayoutParams(-1, dp(42)))
        }
    }
    private fun update(live: Boolean = false, transform: (CanvasItem) -> CanvasItem) { canvas.updateSelected(live, transform) }
    private fun toggle(panel: LinearLayout, label: String, checked: Boolean, change: (Boolean) -> Unit) {
        panel.addView(ui.switchRow(label, null, checked, change))
    }
    private fun options(panel: LinearLayout, label: String, labels: List<String>, selected: Int, change: (Int) -> Unit) {
        addText(panel, label, true)
        val row = ui.segmented(labels, selected, padDp = 10, onPick = change)
        panel.addView(hscroll(row), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
    }
    private fun colorControl(panel: LinearLayout, label: String, current: Int?, allowAuto: Boolean = false, change: (Int?) -> Unit) {
        val row = horizontal().apply {
            addView(ui.text(label, 13f, Palette.TEXT_SOFT, Ui.Weight.MEDIUM), LinearLayout.LayoutParams(0, -2, 1f))
            addView(View(host).apply { background = ui.rounded(current ?: Palette.ACCENT, 8, Palette.BORDER) },
                LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(8) })
            addView(ui.text(if (current == null) "Theme" else String.format(Locale.ROOT, "#%08X", current), 11f, Palette.MUTED))
            addView(ui.text(if (label in openColors) "  ⌄" else "  ›", 16f, Palette.ACCENT_SOFT))
            setPadding(dp(4), dp(8), dp(4), dp(8))
            background = ui.pressable(Palette.INSET, 12, Palette.INPUT_BORDER)
            isClickable = true; isFocusable = true
            contentDescription = label
            setOnClickListener { if (!openColors.add(label)) openColors.remove(label); rebuild() }
        }
        panel.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        if (label !in openColors) return
        val colors = LaunchCanvasModel.wallpaperPalette(prefs) + listOf("Transparent" to Color.TRANSPARENT)
        val swatches = horizontal()
        colors.forEach { (name, value) ->
            val dot = View(host).apply {
                background = ui.pressable(value, 14, if (value == current) Palette.ACCENT else Palette.BORDER)
                contentDescription = "$label: $name"
                isFocusable = true; isClickable = true
                setOnClickListener { change(value); rebuild() }
            }
            swatches.addView(dot, LinearLayout.LayoutParams(dp(43), dp(43)).apply { marginEnd = dp(5) })
        }
        panel.addView(hscroll(swatches), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        val field = field(current?.let { String.format(Locale.ROOT, "#%08X", it) }.orEmpty(), "#AARRGGBB or #RRGGBB")
        val hexRow = horizontal().apply {
            addView(field, LinearLayout.LayoutParams(0, -2, 1f))
            addView(chip("Set hex") {
                val color = runCatching { Color.parseColor(field.text.toString().trim()) }.getOrNull()
                if (color == null) host.toast("Enter a valid hex color") else { hideKeyboard(); change(color); rebuild() }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(5) })
        }
        panel.addView(hexRow)
        if (allowAuto) panel.addView(chip("Use theme color") { change(null); rebuild() })
    }
    private fun field(value: String, hintText: String) = EditText(host).apply {
        setText(value); hint = hintText; setTextColor(Palette.TEXT); setHintTextColor(Palette.MUTED)
        setSingleLine(true); textSize = 15f
        setPadding(dp(10), dp(9), dp(10), dp(9))
        background = ui.rounded(Palette.INSET, 12, Palette.INPUT_BORDER)
        backgroundTintList = null
        contentDescription = hintText
    }
    private fun bindImage(id: String, change: (CanvasItem, String) -> CanvasItem) {
        hideKeyboard()
        host.pickLaunchLayerImage { uri ->
            if (open && canvas.selectedItem()?.id == id) {
                update { change(it, uri.toString()) }; rebuild()
            }
        }
    }
    private fun layers(panel: LinearLayout) {
        line(panel, chip("Add Text") { canvas.addItem(CanvasItem(kind = CanvasItemKind.TEXT, text = "New Text", y = .42f, scale = .9f, bold = true)) },
            chip("Add Button") { canvas.addItem(CanvasItem(kind = CanvasItemKind.BUTTON, text = "Let's Go", y = .78f, scale = .9f, bold = true, bgColor = Palette.ACCENT)) },
            chip("Add Image") { hideKeyboard(); host.pickLaunchLayerImage { uri -> if (open) canvas.addItem(CanvasItem(kind = CanvasItemKind.IMAGE, imageUri = uri.toString(), y = .30f, scale = .9f)) } })
        val item = canvas.selectedItem() ?: return
        line(panel, chip("Duplicate") { canvas.addItem(item.copy(id = UUID.randomUUID().toString(), x = (item.x + .03f).coerceAtMost(1f), y = (item.y + .03f).coerceAtMost(1f))) },
            chip("Delete Element", danger = true) { canvas.removeSelected() })
        line(panel, chip("Reset layer style") {
            update { CanvasItem(id = it.id, kind = it.kind, text = it.text, imageUri = it.imageUri,
                x = it.x, y = it.y, locked = it.locked, visible = it.visible, groupName = it.groupName,
                color = if (it.kind == CanvasItemKind.BUTTON) prefs.launchButtonTextColor else prefs.launchTextColor,
                bgColor = if (it.kind == CanvasItemKind.BUTTON) prefs.launchButtonColor else 0xCC171D1A.toInt()) }
            rebuild()
        }, chip("Redo") { canvas.redoSelection() })
        toggle(panel, "Lock / unlock", item.locked) { checked -> update { it.copy(locked = checked) }; refreshChips() }
        toggle(panel, "Show / hide", item.visible) { checked -> update { it.copy(visible = checked) }; refreshChips() }
        options(panel, "Layer Group", listOf("Ungroup", "A", "B", "C"), listOf("", "A", "B", "C").indexOf(item.groupName)) {
            val name = listOf("", "A", "B", "C")[it]; update { layer -> layer.copy(groupName = name) }; refreshChips()
        }
        line(panel, chip("Back layer") { canvas.moveLayer(-1) }, chip("Forward layer") { canvas.moveLayer(1) })
        slider(panel, "Z-Index / Layer order", 0, canvas.items.lastIndex.coerceAtLeast(0), canvas.selectedIndex.coerceAtLeast(0), onStop = { refreshChips(); rebuild() }) {
            canvas.moveLayer(it - canvas.selectedIndex, notify = false)
        }
    }
    private fun layoutControls(panel: LinearLayout, item: CanvasItem) {
        slider(panel, "Width", 0, 600, item.widthDp.toInt(), { if (it == 0) "Auto" else "${it}dp" }) { v -> update(true) { it.copy(widthDp = v.toFloat()) } }
        slider(panel, "Height", 0, 600, item.heightDp.toInt(), { if (it == 0) "Auto" else "${it}dp" }) { v -> update(true) { it.copy(heightDp = v.toFloat()) } }
        slider(panel, "Padding H", 0, 64, (item.paddingHorizontalDp.takeIf { it >= 0f } ?: item.paddingDp).toInt(), { "${it}dp" }) { v -> update(true) { it.copy(paddingHorizontalDp = v.toFloat()) } }
        slider(panel, "Padding V", 0, 64, (item.paddingVerticalDp.takeIf { it >= 0f } ?: item.paddingDp).toInt(), { "${it}dp" }) { v -> update(true) { it.copy(paddingVerticalDp = v.toFloat()) } }
        if (!item.locked) {
            slider(panel, "Position X", 0, 100, (item.x * 100).roundToInt(), { "$it%" }, { rebuild() }) { canvas.setSelectedPosition(x = it / 100f, live = true) }
            slider(panel, "Position Y", 0, 100, (item.y * 100).roundToInt(), { "$it%" }, { rebuild() }) { canvas.setSelectedPosition(y = it / 100f, live = true) }
            slider(panel, "Size", 30, 350, (item.scale * 100).roundToInt(), { "$it%" }, { rebuild() }) { canvas.scaleSelectedTo(it / 100f) }
            addText(panel, "Rel Pos", true)
            line(panel, chip("Left") { canvas.alignSelected(horizontal = -1); rebuild() }, chip("Center H") { canvas.alignSelected(horizontal = 0); rebuild() }, chip("Right") { canvas.alignSelected(horizontal = 1); rebuild() })
            line(panel, chip("Top") { canvas.alignSelected(vertical = -1); rebuild() }, chip("Center V") { canvas.alignSelected(vertical = 0); rebuild() }, chip("Bottom") { canvas.alignSelected(vertical = 1); rebuild() })
            slider(panel, "Move step", 1, 600, nudgeStep, { "${it}px" }) { nudgeStep = it }
            addText(panel, "Nudge Element", true)
            line(panel, chip("←") { canvas.nudgeSelected(-nudgeStep.toFloat(), 0f); rebuild() }, chip("↑") { canvas.nudgeSelected(0f, -nudgeStep.toFloat()); rebuild() }, chip("↓") { canvas.nudgeSelected(0f, nudgeStep.toFloat()); rebuild() }, chip("→") { canvas.nudgeSelected(nudgeStep.toFloat(), 0f); rebuild() })
        } else addText(panel, "Unlock this layer to move or scale it.")
        slider(panel, "Rotate", -180, 180, item.rotation.toInt(), { "$it°" }) { v -> update(true) { it.copy(rotation = v.toFloat()) } }
        slider(panel, "Opacity", 5, 100, (item.opacity * 100).roundToInt(), { "$it%" }) { v -> update(true) { it.copy(opacity = v / 100f) } }
    }
    private fun textControls(panel: LinearLayout, item: CanvasItem) {
        addText(panel, "Edit Element Text", true)
        labelField = field(item.text, "Element label").apply {
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) { update(true) { it.copy(text = s?.toString().orEmpty()) }; refreshChips() }
            })
            panel.addView(this)
        }
        val fonts = LaunchCanvasModel.fontOptions(prefs).let { options ->
            if (item.customFontPath != null && options.none { it.first == "custom" }) options + ("custom" to "Imported font") else options
        }
        options(panel, "Font", fonts.map { it.second }, fonts.indexOfFirst { it.first == item.font }) { i ->
            update { it.copy(font = fonts[i].first, customFontPath = if (fonts[i].first == "custom") it.customFontPath else null) }
        }
        panel.addView(chip("Import font TTF / OTF") { hideKeyboard(); fontLayer = canvas.selectedItem()?.id; host.pickLaunchCustomFont() })
        colorControl(panel, "Color", item.color) { v -> v?.let { c -> update { it.copy(color = c) } } }
        slider(panel, "Text size", 0, 100, item.textSp.toInt(), { if (it == 0) "Auto" else "${it}sp" }) { v -> update(true) { it.copy(textSp = v.toFloat()) } }
        slider(panel, "Spacing", -1, 40, if (item.letterSpacing < 0f) -1 else (item.letterSpacing * 100).roundToInt(), { if (it < 0) "Auto" else "${it}%" }) { v -> update(true) { it.copy(letterSpacing = if (v < 0) -1f else v / 100f) } }
        options(panel, "Text align", listOf("Left", "Center", "Right"), listOf("left", "center", "right").indexOf(item.textAlign)) { i -> update { it.copy(textAlign = listOf("left", "center", "right")[i]) } }
        toggle(panel, "Bold", item.bold) { v -> update { it.copy(bold = v) } }
        toggle(panel, "Italic", item.italic) { v -> update { it.copy(italic = v) } }
        toggle(panel, "Uppercase", item.uppercase) { v -> update { it.copy(uppercase = v) } }
        toggle(panel, "Underline", item.underline) { v -> update { it.copy(underline = v) } }
        line(panel, chip("Text texture") { bindImage(item.id) { layer, uri -> layer.copy(textTextureUri = uri) } },
            chip("Clear text texture") { update { it.copy(textTextureUri = null) }; rebuild() })
        options(panel, "Text Effect", listOf("None", "Shadow", "Glow"), if (!item.shadow) 0 else listOf("none", "shadow", "glow").indexOf(item.textEffect)) { i ->
            update { it.copy(textEffect = listOf("none", "shadow", "glow")[i], shadow = i != 0, shadowRadius = if (i != 0) it.shadowRadius.coerceAtLeast(3f) else it.shadowRadius) }
            rebuild()
        }
    }
    private fun imageControls(panel: LinearLayout, item: CanvasItem) {
        options(panel, "Image fit", listOf("Fit", "Crop", "Stretch"), listOf("fit", "crop", "stretch").indexOf(item.imageFit)) { i -> update { it.copy(imageFit = listOf("fit", "crop", "stretch")[i]) } }
        panel.addView(chip("Replace image") { bindImage(item.id) { layer, uri -> layer.copy(imageUri = uri) } })
    }
    private fun surfaceControls(panel: LinearLayout, item: CanvasItem) {
        colorControl(panel, "Fill color", item.bgColor) { v -> v?.let { color -> update { it.copy(bgColor = color, surfaceOpacity = -1f, radiusDp = if (it.kind == CanvasItemKind.BUTTON) it.radiusDp else it.radiusDp.coerceAtLeast(0f)) } } }
        toggle(panel, "Transparent Background", item.surfaceOpacity == 0f) { transparent -> update { it.copy(surfaceOpacity = if (transparent) 0f else 1f) }; rebuild() }
        slider(panel, "Background Opacity", 0, 100, if (item.surfaceOpacity >= 0f) (item.surfaceOpacity * 100).roundToInt() else (Color.alpha(item.bgColor) * 100f / 255f).roundToInt(), { "$it%" }) { v -> update(true) { it.copy(surfaceOpacity = v / 100f) } }
        line(panel, chip("Bg Texture Image") { bindImage(item.id) { layer, uri -> layer.copy(surfaceTextureUri = uri, surfaceOpacity = if (layer.surfaceOpacity == 0f) 1f else layer.surfaceOpacity) } },
            chip("Clear Bg Img") { update { it.copy(surfaceTextureUri = null) }; rebuild() })
        toggle(panel, "Gradient", item.gradient) { enabled -> update { it.copy(gradient = enabled) }; rebuild() }
        if (item.gradient) {
            options(panel, "Gradient direction", dirLabels, dirKeys.indexOf(item.gradientDirection)) { i -> update { it.copy(gradientDirection = dirKeys[i]) } }
            colorControl(panel, "Gradient end color", item.gradientColor) { v -> v?.let { color -> update { it.copy(gradientColor = color) } } }
        }
        slider(panel, "Corner radius", -1, 150, item.radiusDp.toInt(), { if (it < 0) "Auto" else "${it}dp" }) { v -> update(true) { it.copy(radiusDp = v.toFloat()) } }
        line(panel, chip("Auto") { update { it.copy(radiusDp = -1f) }; rebuild() }, chip("Square (0)") { update { it.copy(radiusDp = 0f) }; rebuild() },
            chip("Soft (12)") { update { it.copy(radiusDp = 12f) }; rebuild() })
        line(panel, chip("Round (20)") { update { it.copy(radiusDp = 20f) }; rebuild() }, chip("Pill (40)") { update { it.copy(radiusDp = 40f) }; rebuild() })
        toggle(panel, "Border", item.outline) { enabled -> update { it.copy(outline = enabled, radiusDp = if (it.kind == CanvasItemKind.BUTTON) it.radiusDp else it.radiusDp.coerceAtLeast(0f)) } }
        colorControl(panel, "Border color", item.borderColor) { v -> v?.let { color -> update { it.copy(borderColor = color, outline = true, radiusDp = if (it.kind == CanvasItemKind.BUTTON) it.radiusDp else it.radiusDp.coerceAtLeast(0f)) } } }
        slider(panel, "Border width", 0, 20, item.borderWidth.toInt(), { "${it}dp" }) { v -> update(true) { it.copy(borderWidth = v.toFloat(), outline = v > 0, radiusDp = if (it.kind == CanvasItemKind.BUTTON) it.radiusDp else it.radiusDp.coerceAtLeast(0f)) } }
        slider(panel, "Border radius", -1, 150, item.borderRadiusDp.toInt(), { if (it < 0) "Match Corner" else "${it}dp" }) { v -> update(true) { it.copy(borderRadiusDp = v.toFloat()) } }
        line(panel, chip("Match Corner") { update { it.copy(borderRadiusDp = -1f) }; rebuild() }, chip("Square (0)") { update { it.copy(borderRadiusDp = 0f) }; rebuild() }, chip("Round (20)") { update { it.copy(borderRadiusDp = 20f) }; rebuild() })
    }
    private fun shadowControls(panel: LinearLayout, item: CanvasItem) {
        toggle(panel, "Shadow", item.shadow) { enabled -> update { it.copy(shadow = enabled, textEffect = if (enabled && it.textEffect == "none") "shadow" else it.textEffect) }; rebuild() }
        slider(panel, "Shadow blur", 0, 24, item.shadowRadius.toInt(), { "${it}dp" }) { v -> update(true) { it.copy(shadowRadius = v.toFloat(), shadow = v > 0, textEffect = if (it.textEffect == "none") "shadow" else it.textEffect) } }
        if (item.kind != CanvasItemKind.IMAGE) {
            colorControl(panel, "Shadow color", item.shadowColor) { v -> v?.let { color -> update { it.copy(shadowColor = color, shadow = true, textEffect = if (it.textEffect == "none") "shadow" else it.textEffect) } } }
            slider(panel, "Shadow X", -24, 24, item.shadowX.toInt(), { "${it}dp" }) { v -> update(true) { it.copy(shadowX = v.toFloat(), shadow = true, textEffect = "shadow") } }
            slider(panel, "Shadow Y", -24, 24, item.shadowY.toInt(), { "${it}dp" }) { v -> update(true) { it.copy(shadowY = v.toFloat(), shadow = true, textEffect = "shadow") } }
        }
        slider(panel, "Surface shadow depth", 0, 24, item.surfaceShadowDepth.toInt(), { "${it}dp" }) { v -> update(true) { it.copy(surfaceShadowDepth = v.toFloat()) } }
    }
    private fun fillControls(panel: LinearLayout, item: CanvasItem) {
        addText(panel, "Independent launch progress. Tap the startup button to skip; automatic launch still completes in 3 seconds.")
        options(panel, "Fill style", listOf("Wipe", "Fade", "None"), listOf("wipe", "fade", "none").indexOf(item.fillMode)) { i ->
            update { it.copy(fillMode = listOf("wipe", "fade", "none")[i]) }; canvas.playSelectedFill()
        }
        options(panel, "Direction", dirLabels, dirKeys.indexOf(item.fillDirection)) { i -> update { it.copy(fillDirection = dirKeys[i]) }; canvas.playSelectedFill() }
        slider(panel, "Duration", 500, 3000, item.fillDurationMs, { String.format(Locale.ROOT, "%.2fs", it / 1000f) }, { canvas.playSelectedFill() }) { v ->
            update(true) { it.copy(fillDurationMs = v) }
        }
        colorControl(panel, "Fill start color", item.fillColor, true) { v -> update { it.copy(fillColor = v) }; canvas.playSelectedFill() }
        colorControl(panel, "Fill end color", item.fillColorEnd, true) { v -> update { it.copy(fillColorEnd = v) }; canvas.playSelectedFill() }
        line(panel, chip("Preview fill", true) { canvas.playSelectedFill() }, chip("Theme fill colors") { update { it.copy(fillColor = null, fillColorEnd = null) }; canvas.playSelectedFill(); rebuild() })
    }
}
