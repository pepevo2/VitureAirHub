package com.example.vitureairhub

import android.app.ActivityOptions
import android.app.Presentation
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.media.AudioManager
import android.os.Bundle
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.abs
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity(), SensorEventListener {

    private lateinit var displayManager: DisplayManager
    private lateinit var sensorManager: SensorManager
    private lateinit var audioManager: AudioManager
    private var rotationSensor: Sensor? = null

    private var glassesPresentation: GlassesHubPresentation? = null
    private var vitureDisplayId: Int = Display.INVALID_DISPLAY
    private var isHubVisible = false

    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)
    private var baselineYaw = 0f
    private var baselinePitch = 0f
    private var currentYaw = 0f
    private var currentPitch = 0f
    private var isCalibrated = false

    private val sensitivityX = 2.4f
    private val sensitivityY = 3.0f

    private var cursorNormX = 0.5f
    private var cursorNormY = 0.5f

    // Trackpad táctil híbrido
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isDragging = false

    private lateinit var statusLabel: TextView
    private lateinit var toggleHubBtn: Button
    private lateinit var dimOverlay: View
    private var isOledDimmed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)

        val rootPhone = FrameLayout(this)

        val phoneBg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#06080F"), Color.parseColor("#0E1529"))
        )

        val mainColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = phoneBg
            setPadding(40, 48, 40, 40)
        }

        val title = TextView(this).apply {
            text = "VITURE Air Hub"
            setTextColor(Color.WHITE)
            textSize = 24f
            gravity = Gravity.CENTER
            paint.isFakeBoldText = true
        }

        statusLabel = TextView(this).apply {
            text = "Buscando lentes VITURE..."
            setTextColor(Color.parseColor("#9BA6C4"))
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 24)
        }

        // Zona de Trackpad / Láser en el Fold7
        val trackpad = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#141C33"))
                cornerRadius = 36f
                setStroke(2, Color.parseColor("#3360A5FA"))
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { bottomMargin = 24 }
            layoutParams = lp
        }

        val trackpadHint = TextView(this).apply {
            text = "TRACKPAD + LÁSER\n\nApunta con el Fold7 o desliza el dedo.\nToca aquí para abrir la app."
            setTextColor(Color.parseColor("#64748B"))
            textSize = 15f
            gravity = Gravity.CENTER
        }
        trackpad.addView(
            trackpadHint,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        )

        trackpad.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    touchDownX = event.x
                    touchDownY = event.y
                    lastTouchX = event.x
                    lastTouchY = event.y
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - lastTouchX
                    val dy = event.y - lastTouchY
                    if (abs(event.x - touchDownX) > 18 || abs(event.y - touchDownY) > 18) {
                        isDragging = true
                    }
                    if (isDragging && isHubVisible && trackpad.width > 0 && trackpad.height > 0) {
                        cursorNormX = (cursorNormX + (dx / trackpad.width) * 1.15f).coerceIn(0f, 1f)
                        cursorNormY = (cursorNormY + (dy / trackpad.height) * 1.15f).coerceIn(0f, 1f)
                        glassesPresentation?.updateCursor(cursorNormX, cursorNormY)
                    }
                    lastTouchX = event.x
                    lastTouchY = event.y
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDragging && isHubVisible) {
                        val clicked = glassesPresentation?.triggerClick(cursorNormX, cursorNormY) ?: false
                        if (!clicked) {
                            statusLabel.text = "Apunta sobre una tarjeta y toca de nuevo"
                        }
                    }
                    true
                }
                else -> false
            }
        }

        // Controles multimedia
        val mediaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 20 }
            layoutParams = lp
        }

        mediaRow.addView(createControlButton("⏮") { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS) })
        mediaRow.addView(createControlButton("⏯") { sendMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) })
        mediaRow.addView(createControlButton("⏭") { sendMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT) })
        mediaRow.addView(createControlButton("VOL −") { adjustVolume(AudioManager.ADJUST_LOWER) })
        mediaRow.addView(createControlButton("VOL +") { adjustVolume(AudioManager.ADJUST_RAISE) })

        // Fila inferior: Mostrar/Ocultar Hub + Recentrar + Modo OLED
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        toggleHubBtn = Button(this).apply {
            text = "MOSTRAR HUB"
            setTextColor(Color.WHITE)
            textSize = 12f
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0F766E"))
                cornerRadius = 32f
                setStroke(2, Color.parseColor("#2DD4BF"))
            }
            layoutParams = LinearLayout.LayoutParams(0, 120, 1.1f).apply { rightMargin = 8 }
            setOnClickListener { toggleHubVisibility() }
        }

        val recenterBtn = Button(this).apply {
            text = "RECENTRAR"
            setTextColor(Color.WHITE)
            textSize = 12f
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1D4ED8"))
                cornerRadius = 32f
                setStroke(2, Color.parseColor("#60A5FA"))
            }
            layoutParams = LinearLayout.LayoutParams(0, 120, 1f).apply {
                leftMargin = 8
                rightMargin = 8
            }
            setOnClickListener { recenterPointer() }
        }

        val oledBtn = Button(this).apply {
            text = "OLED"
            setTextColor(Color.parseColor("#E2E8F0"))
            textSize = 12f
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                cornerRadius = 32f
                setStroke(2, Color.parseColor("#475569"))
            }
            layoutParams = LinearLayout.LayoutParams(0, 120, 0.8f).apply { leftMargin = 8 }
            setOnClickListener { toggleOledMode() }
        }

        actionRow.addView(toggleHubBtn)
        actionRow.addView(recenterBtn)
        actionRow.addView(oledBtn)

        mainColumn.addView(title)
        mainColumn.addView(statusLabel)
        mainColumn.addView(trackpad)
        mainColumn.addView(mediaRow)
        mainColumn.addView(actionRow)

        rootPhone.addView(
            mainColumn,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // Capa negra para ahorro OLED (doble toque para volver)
        dimOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
            val exitHint = TextView(this@MainActivity).apply {
                text = "Modo OLED activo\nToca 2 veces para volver"
                setTextColor(Color.parseColor("#22FFFFFF"))
                textSize = 13f
                gravity = Gravity.CENTER
            }
            addView(
                exitHint,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.CENTER
                )
            )
            var lastTapTime = 0L
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_UP) {
                    val now = System.currentTimeMillis()
                    if (now - lastTapTime < 350L) {
                        toggleOledMode()
                    } else if (isHubVisible) {
                        glassesPresentation?.triggerClick(cursorNormX, cursorNormY)
                    }
                    lastTapTime = now
                    true
                } else {
                    true
                }
            }
        }
        rootPhone.addView(
            dimOverlay,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        setContentView(rootPhone)
        setupDisplayListener()
        checkForGlassesDisplay()
    }

    private fun createControlButton(label: String, action: () -> Unit): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 12f
            setPadding(0, 0, 0, 0)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1A233A"))
                cornerRadius = 24f
                setStroke(1, Color.parseColor("#33FFFFFF"))
            }
            layoutParams = LinearLayout.LayoutParams(0, 108, 1f).apply {
                setMargins(6, 0, 6, 0)
            }
            setOnClickListener { action() }
        }
    }

    private fun toggleHubVisibility() {
        val presentation = glassesPresentation
        if (presentation == null) {
            checkForGlassesDisplay()
            return
        }
        if (isHubVisible) {
            hideHub()
        } else {
            showHub()
        }
    }

    private fun showHub() {
        glassesPresentation?.let {
            it.show()
            isHubVisible = true
            toggleHubBtn.text = "OCULTAR HUB"
            statusLabel.text = "Hub visible ✓ — Apunta y toca para abrir"
        }
    }

    private fun hideHub() {
        glassesPresentation?.let {
            it.hide()
            isHubVisible = false
            toggleHubBtn.text = "MOSTRAR HUB"
        }
    }

    private fun toggleOledMode() {
        isOledDimmed = !isOledDimmed
        dimOverlay.visibility = if (isOledDimmed) View.VISIBLE else View.GONE
    }

    private fun sendMediaKey(keyCode: Int) {
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audioManager.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun adjustVolume(direction: Int) {
        audioManager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            direction,
            AudioManager.FLAG_SHOW_UI
        )
    }

    private fun setupDisplayListener() {
        displayManager.registerDisplayListener(object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = checkForGlassesDisplay()
            override fun onDisplayRemoved(displayId: Int) {
                if (displayId == vitureDisplayId) {
                    glassesPresentation?.dismiss()
                    glassesPresentation = null
                    vitureDisplayId = Display.INVALID_DISPLAY
                    isHubVisible = false
                    toggleHubBtn.text = "MOSTRAR HUB"
                    statusLabel.text = "Lentes desconectados"
                }
            }
            override fun onDisplayChanged(displayId: Int) {}
        }, null)
    }

    private fun checkForGlassesDisplay() {
        val displays = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
        val externalDisplay = displays.firstOrNull()

        if (externalDisplay != null && glassesPresentation == null) {
            vitureDisplayId = externalDisplay.displayId
            glassesPresentation = GlassesHubPresentation(this, externalDisplay) { label, packages ->
                statusLabel.text = "Abriendo $label..."
                launchAppSmart(label, packages)
            }
            showHub()
        }
    }

    private fun recenterPointer() {
        baselineYaw = currentYaw
        baselinePitch = currentPitch
        cursorNormX = 0.5f
        cursorNormY = 0.5f
        isCalibrated = true
        glassesPresentation?.updateCursor(cursorNormX, cursorNormY)
        Toast.makeText(this, "Láser centrado", Toast.LENGTH_SHORT).show()
    }

    private fun launchAppSmart(label: String, candidatePackages: List<String>) {
        var launchIntent: Intent? = null
        var matchedPkg: String? = null

        for (pkg in candidatePackages) {
            val intent = packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                launchIntent = intent
                matchedPkg = pkg
                break
            }
        }

        if (launchIntent == null) {
            Toast.makeText(this, "$label no está instalada", Toast.LENGTH_LONG).show()
            statusLabel.text = "No se encontró $label instalada en el teléfono"
            return
        }

        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)

        // Intentar primero en la pantalla de los lentes y ocultar el Hub para dejar ver la app
        if (vitureDisplayId != Display.INVALID_DISPLAY) {
            try {
                val options = ActivityOptions.makeBasic()
                    .setLaunchDisplayId(vitureDisplayId)
                    .toBundle()
                startActivity(launchIntent, options)
                hideHub()
                statusLabel.text = "$label abierta — Toca MOSTRAR HUB para cambiar"
                return
            } catch (e: Exception) {
                statusLabel.text = "Respaldo: abriendo $label en pantalla principal..."
            }
        }

        // Respaldo: abrir directamente si el sistema restringe setLaunchDisplayId
        try {
            startActivity(launchIntent)
            hideHub()
            statusLabel.text = "$label abierta ($matchedPkg)"
        } catch (e: Exception) {
            Toast.makeText(this, "Error al abrir $label: ${e.message}", Toast.LENGTH_LONG).show()
            statusLabel.text = "Error: ${e.message}"
        }
    }

    override fun onResume() {
        super.onResume()
        rotationSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_GAME_ROTATION_VECTOR) return

        SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
        SensorManager.getOrientation(rotationMatrix, orientationAngles)

        currentYaw = orientationAngles[0]
        currentPitch = orientationAngles[1]

        if (!isCalibrated) {
            baselineYaw = currentYaw
            baselinePitch = currentPitch
            isCalibrated = true
        }

        if (!isDragging && isHubVisible) {
            val deltaYaw = normalizeAngle(currentYaw - baselineYaw)
            val deltaPitch = normalizeAngle(currentPitch - baselinePitch)

            cursorNormX = (0.5f + (deltaYaw * sensitivityX)).coerceIn(0f, 1f)
            cursorNormY = (0.5f + (deltaPitch * sensitivityY)).coerceIn(0f, 1f)

            glassesPresentation?.updateCursor(cursorNormX, cursorNormY)
        }
    }

    private fun normalizeAngle(angle: Float): Float {
        var a = angle
        while (a > Math.PI) a -= (2 * Math.PI).toFloat()
        while (a < -Math.PI) a += (2 * Math.PI).toFloat()
        return a
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

class GlassesHubPresentation(
    context: Context,
    display: Display,
    private val onAppSelected: (String, List<String>) -> Unit
) : Presentation(context, display) {

    private lateinit var rootFrame: FrameLayout
    private lateinit var cursorHalo: View
    private lateinit var cursorDot: View

    private data class AppItem(
        val label: String,
        val packages: List<String>,
        val accentHex: String
    )

    private data class AppCard(
        val view: LinearLayout,
        val item: AppItem,
        val normalBg: GradientDrawable,
        val hoverBg: GradientDrawable
    )

    private val appCards = mutableListOf<AppCard>()
    private var hoveredCard: AppCard? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val spaceBg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.parseColor("#04060D"),
                Color.parseColor("#0B1021"),
                Color.parseColor("#080614")
            )
        )

        rootFrame = FrameLayout(context).apply {
            background = spaceBg
        }

        val contentContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }

        val header = TextView(context).apply {
            text = "SPACE HUB"
            setTextColor(Color.parseColor("#F1F5F9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            letterSpacing = 0.25f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 8)
        }

        val subheader = TextView(context).apply {
            text = "Apunta con tu Fold7 y toca para reproducir"
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 44)
        }

        val allApps = listOf(
            AppItem("Netflix", listOf("com.netflix.mediaclient"), "#E50914"),
            AppItem("Disney+", listOf("com.disney.disneyplus"), "#113CCF"),
            AppItem("Apple TV", listOf("com.apple.atve.androidtv.appletv", "com.apple.tv"), "#CBD5E1"),
            AppItem("Max (HBO)", listOf("com.wbd.stream", "com.hbo.hbonow"), "#7C3AED"),
            AppItem("Prime Video", listOf("com.amazon.avod.thirdpartyclient"), "#00A8E1"),
            AppItem("YouTube", listOf("com.google.android.youtube"), "#FF0000"),
            AppItem("Chrome", listOf("com.android.chrome"), "#34D399"),
            AppItem("Firefox", listOf("org.mozilla.firefox"), "#FF7139")
        )

        val row1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val row2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        allApps.forEachIndexed { index, item ->
            val accent = Color.parseColor(item.accentHex)
            val normalBg = GradientDrawable().apply {
                setColor(Color.parseColor("#CC141B2D"))
                cornerRadius = 32f
                setStroke(2, Color.parseColor("#33FFFFFF"))
            }
            val hoverBg = GradientDrawable().apply {
                setColor(Color.parseColor("#EE1E293B"))
                cornerRadius = 32f
                setStroke(5, accent)
            }

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = normalBg
                val lp = LinearLayout.LayoutParams(240, 220).apply {
                    setMargins(20, 18, 20, 18)
                }
                layoutParams = lp
                setPadding(16, 16, 16, 16)
            }

            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(accent)
                }
                layoutParams = LinearLayout.LayoutParams(24, 24).apply {
                    bottomMargin = 20
                }
            }

            val nameView = TextView(context).apply {
                text = item.label
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                gravity = Gravity.CENTER
                paint.isFakeBoldText = true
            }

            card.addView(dot)
            card.addView(nameView)

            appCards.add(AppCard(card, item, normalBg, hoverBg))
            if (index < 4) row1.addView(card) else row2.addView(card)
        }

        contentContainer.addView(header)
        contentContainer.addView(subheader)
        contentContainer.addView(row1)
        contentContainer.addView(row2)

        rootFrame.addView(
            contentContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        cursorHalo = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#4438BDF8"))
                setStroke(3, Color.parseColor("#AA38BDF8"))
            }
            elevation = 20f
        }
        rootFrame.addView(cursorHalo, FrameLayout.LayoutParams(54, 54))

        cursorDot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
            }
            elevation = 22f
        }
        rootFrame.addView(cursorDot, FrameLayout.LayoutParams(14, 14))

        setContentView(rootFrame)
    }

    fun updateCursor(normX: Float, normY: Float) {
        if (!::rootFrame.isInitialized || rootFrame.width == 0 || rootFrame.height == 0) return
        val px = normX * rootFrame.width
        val py = normY * rootFrame.height

        cursorHalo.x = px - 27f
        cursorHalo.y = py - 27f
        cursorDot.x = px - 7f
        cursorDot.y = py - 7f

        val found = findCardAt(px.roundToInt(), py.roundToInt())
        if (found != hoveredCard) {
            hoveredCard?.let {
                it.view.background = it.normalBg
                it.view.animate().scaleX(1.0f).scaleY(1.0f).setDuration(120).start()
            }
            hoveredCard = found
            hoveredCard?.let {
                it.view.background = it.hoverBg
                it.view.animate().scaleX(1.08f).scaleY(1.08f).setDuration(120).start()
            }
        }
    }

    private fun findCardAt(tapX: Int, tapY: Int): AppCard? {
        val location = IntArray(2)
        for (card in appCards) {
            card.view.getLocationInWindow(location)
            val left = location[0]
            val top = location[1]
            val right = left + card.view.width
            val bottom = top + card.view.height

            if (tapX in left..right && tapY in top..bottom) {
                return card
            }
        }
        return null
    }

    fun triggerClick(normX: Float, normY: Float): Boolean {
        if (!::rootFrame.isInitialized || rootFrame.width == 0) return false
        val tapX = (normX * rootFrame.width).roundToInt()
        val tapY = (normY * rootFrame.height).roundToInt()

        val card = findCardAt(tapX, tapY)
        if (card != null) {
            onAppSelected(card.item.label, card.item.packages)
            return true
        }
        return false
    }
}
