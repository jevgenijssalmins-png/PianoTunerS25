package com.jsfirm.pianotuner

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.*
import java.util.ArrayDeque
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var noteView: TextView
    private lateinit var freqView: TextView
    private lateinit var centsView: TextView
    private lateinit var meterView: TuningMeterView
    private lateinit var analysisView: TextView
    private lateinit var statusView: TextView
    private lateinit var calibrationView: TextView

    @Volatile private var running = false
    @Volatile private var showHarmonics = false
    private var recorder: AudioRecord? = null
    private var audioThread: Thread? = null

    private val sampleRate = 44100
    private val frameSize = 8192

    private var referenceA4Tenths = 4400
    private val referenceA4: Double
        get() = referenceA4Tenths / 10.0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        referenceA4Tenths = getSharedPreferences(
            "piano_tuner_settings",
            MODE_PRIVATE
        ).getInt("reference_a4_tenths", 4400).coerceIn(4300, 4500)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 32, 32, 32)
            setBackgroundColor(Color.rgb(16, 18, 22))
        }

        root.addView(makeText("PIANO TUNER S25", 22f))

        noteView = makeText("—", 72f)
        freqView = makeText("0.00 Hz", 32f)
        centsView = makeText("0.0 cents", 26f)
        calibrationView = makeText("", 20f)
        statusView = makeText("Ожидание микрофона", 16f)
        analysisView = makeText("Сыграйте ноту для анализа обертонов", 14f).apply {
            visibility = View.GONE
            setLineSpacing(2f, 1f)
        }

        root.addView(noteView)
        root.addView(freqView)
        root.addView(centsView)
        meterView = TuningMeterView(this)
        val meterHeight = (64 * resources.displayMetrics.density).toInt()
        root.addView(
            meterView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                meterHeight
            )
        )
        root.addView(makeText("−50¢       −25¢       0       +25¢       +50¢", 14f))
        root.addView(calibrationView)

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val minusButton = Button(this).apply {
            text = "−"
            textSize = 24f
            setOnClickListener {
                adjustReference(-1)
            }
        }

        val plusButton = Button(this).apply {
            text = "+"
            textSize = 24f
            setOnClickListener {
                adjustReference(1)
            }
        }

        controls.addView(
            minusButton,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )

        val resetButton = Button(this).apply {
            text = "440 Hz"
            setOnClickListener {
                referenceA4Tenths = 4400
                getSharedPreferences(
                    "piano_tuner_settings",
                    MODE_PRIVATE
                ).edit()
                    .putInt("reference_a4_tenths", referenceA4Tenths)
                    .apply()
                updateCalibrationDisplay()
            }
        }

        controls.addView(
            minusButton,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        controls.addView(
            resetButton,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        controls.addView(
            plusButton,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )

        root.addView(controls)

        val analysisButton = Button(this).apply {
            text = "ПОКАЗАТЬ ОБЕРТОНЫ"
            setOnClickListener {
                showHarmonics = !showHarmonics
                text = if (showHarmonics) "СКРЫТЬ ОБЕРТОНЫ" else "ПОКАЗАТЬ ОБЕРТОНЫ"
                analysisView.visibility = if (showHarmonics) View.VISIBLE else View.GONE
                if (showHarmonics) analysisView.text = "Анализирую звук..."
            }
        }
        root.addView(analysisButton)
        root.addView(analysisView)
        root.addView(statusView)

        setContentView(root)

        updateCalibrationDisplay()
        checkMicrophonePermission()
    }

    private fun makeText(value: String, size: Float): TextView {
        return TextView(this).apply {
            text = value
            textSize = size
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 16, 0, 16)
        }
    }

    private fun updateCalibrationDisplay() {
        calibrationView.text = String.format(
            Locale.US,
            "Эталон A4: %.1f Hz",
            referenceA4
        )
    }

    private fun adjustReference(direction: Int) {
        referenceA4Tenths = (referenceA4Tenths + direction)
            .coerceIn(4300, 4500)

        getSharedPreferences(
            "piano_tuner_settings",
            MODE_PRIVATE
        ).edit()
            .putInt("reference_a4_tenths", referenceA4Tenths)
            .apply()

        updateCalibrationDisplay()
    }

    private fun checkMicrophonePermission() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED) {
            startAudio()
        } else {
            requestPermissions(
                arrayOf(Manifest.permission.RECORD_AUDIO), 100
            )
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode, permissions, grantResults
        )

        if (requestCode == 100 &&
            grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startAudio()
        } else {
            statusView.text = "Нет доступа к микрофону"
        }
    }

    private fun startAudio() {
        if (running) return

        val minBuffer = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        if (minBuffer <= 0) {
            statusView.text = "Ошибка аудиосистемы"
            return
        }

        try {
            recorder = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, frameSize * 2)
            )

            if (recorder?.state != AudioRecord.STATE_INITIALIZED) {
                statusView.text = "Не удалось открыть микрофон"
                recorder?.release()
                recorder = null
                return
            }

            recorder?.startRecording()
            running = true
            statusView.text = "Микрофон работает"

            audioThread = Thread {
                Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)

                val buffer = ShortArray(frameSize)
                val history = ArrayDeque<Double>()
                var lastUpdate = 0L
                var lastStatusUpdate = 0L
                var lastSignalAt = SystemClock.elapsedRealtime()
                var hasDisplayedPitch = false
                var lastAnalysisUpdate = 0L

                while (running) {
                    var samplesRead = 0
                    while (running && samplesRead < frameSize) {
                        val count = recorder?.read(
                            buffer,
                            samplesRead,
                            frameSize - samplesRead
                        ) ?: -1

                        if (count < 0) {
                            running = false
                            runOnUiThread {
                                statusView.text = "Ошибка чтения микрофона ($count)"
                            }
                            break
                        }

                        if (count == 0) {
                            Thread.yield()
                            continue
                        }

                        samplesRead += count
                    }

                    if (!running) break

                    val frequency = detectFrequency(buffer)
                    val now = SystemClock.elapsedRealtime()

                    if (frequency > 0.0) {
                        if (history.isNotEmpty()) {
                            val median = history.sorted()[history.size / 2]
                            val deviationCents =
                                abs(1200.0 * ln(frequency / median) / ln(2.0))

                            // A new piano key may differ by far more than 100 cents.
                            // Start a fresh track instead of rejecting it forever.
                            if (deviationCents >= 100.0) {
                                history.clear()
                            }
                        }

                        history.addLast(frequency)
                        if (history.size > 5) {
                            history.removeFirst()
                        }
                        lastSignalAt = now

                        if (showHarmonics && now - lastAnalysisUpdate >= 500) {
                            lastAnalysisUpdate = now
                            val sortedHistory = history.sorted()
                            val smoothedFrequency = sortedHistory[sortedHistory.size / 2]
                            val analysis = analyzePartials(buffer, smoothedFrequency)
                            runOnUiThread {
                                if (showHarmonics) analysisView.text = analysis
                            }
                        }

                        // Require a second matching frame after a pitch jump to
                        // reject one-frame glitches while still following new notes.
                        if (!hasDisplayedPitch || history.size >= 2) {
                            val sorted = history.sorted()
                            val stableFrequency = sorted[sorted.size / 2]

                            if (!hasDisplayedPitch || now - lastUpdate >= 100) {
                                lastUpdate = now
                                hasDisplayedPitch = true

                                runOnUiThread {
                                    showPitch(stableFrequency)
                                    statusView.text = "Сигнал обнаружен"
                                }
                            }
                        }
                    } else if (hasDisplayedPitch && now - lastSignalAt >= 400) {
                        history.clear()
                        hasDisplayedPitch = false
                        lastUpdate = now

                        runOnUiThread {
                            noteView.text = "—"
                            freqView.text = "0.00 Hz"
                            centsView.text = "0.0 cents"
                            meterView.clear()
                            if (showHarmonics) analysisView.text = "Обертоны: нет сигнала"
                            statusView.text = "Слушаю звук..."
                        }
                    } else if (!hasDisplayedPitch && now - lastStatusUpdate >= 500) {
                        lastStatusUpdate = now
                        runOnUiThread {
                            statusView.text = "Слушаю звук..."
                        }
                    }
                }
            }

            audioThread?.start()

        } catch (e: Exception) {
            running = false
            statusView.text = "Ошибка микрофона: ${e.message}"
        }
    }

    private fun detectFrequency(data: ShortArray): Double {
        val size = data.size
        val samples = DoubleArray(size)

        var mean = 0.0

        for (value in data) {
            mean += value.toDouble()
        }

        mean /= size

        var energy = 0.0

        for (i in data.indices) {
            samples[i] = data[i].toDouble() - mean
            energy += samples[i] * samples[i]
        }

        val rms = sqrt(energy / size)

        if (rms < 100.0) return 0.0

        val minLag = (sampleRate / 4200.0).toInt().coerceAtLeast(2)
        val maxLag = (sampleRate / 27.5).toInt().coerceAtMost(size / 2)

        val cmnd = DoubleArray(maxLag + 1)
        var runningSum = 0.0

        for (lag in 1..maxLag) {
            var sum = 0.0
            var i = 0

            while (i < size - maxLag) {
                val delta = samples[i] - samples[i + lag]
                sum += delta * delta
                i += 2
            }

            if (lag >= minLag) {
                runningSum += sum
                cmnd[lag] = if (runningSum > 0.0) {
                    sum * (lag - minLag + 1) / runningSum
                } else {
                    1.0
                }
            }
        }

        val threshold = 0.18
        var bestLag = -1

        for (lag in minLag until maxLag) {
            if (cmnd[lag] < threshold) {
                var selected = lag

                while (selected + 1 < maxLag &&
                    cmnd[selected + 1] < cmnd[selected]) {
                    selected++
                }

                bestLag = selected
                break
            }
        }

        if (bestLag == -1) {
            var minimum = 1.0

            for (lag in minLag..maxLag) {
                if (cmnd[lag] < minimum) {
                    minimum = cmnd[lag]
                    bestLag = lag
                }
            }

            if (minimum > 0.35) return 0.0
        }

        if (bestLag <= 1 || bestLag >= maxLag) return 0.0

        val left = cmnd[bestLag - 1]
        val center = cmnd[bestLag]
        val right = cmnd[bestLag + 1]

        val denominator = left - 2.0 * center + right

        val correction = if (abs(denominator) > 0.000001) {
            0.5 * (left - right) / denominator
        } else {
            0.0
        }

        val refinedLag = bestLag + correction

        if (refinedLag <= 0.0) return 0.0

        val frequency = sampleRate / refinedLag

        return if (frequency in 27.5..4200.0) frequency else 0.0
    }

    private data class PartialMeasurement(
        val number: Int,
        val frequency: Double,
        val magnitude: Double
    )

    private fun analyzePartials(data: ShortArray, fundamental: Double): String {
        val size = data.size
        val mean = data.sumOf { it.toDouble() } / size
        val real = DoubleArray(size)
        val imaginary = DoubleArray(size)

        for (index in data.indices) {
            val hann = 0.5 - 0.5 * cos(2.0 * Math.PI * index / (size - 1))
            real[index] = (data[index] - mean) * hann
        }
        fft(real, imaginary)

        val binWidth = sampleRate.toDouble() / size
        val partials = mutableListOf<PartialMeasurement>()
        val strongestMagnitude = run {
            var maximum = 0.0
            for (bin in 2 until size / 2) {
                maximum = maxOf(maximum, hypot(real[bin], imaginary[bin]))
            }
            maximum
        }

        for (number in 1..6) {
            val target = fundamental * number
            if (target >= sampleRate * 0.48) break

            val centerBin = (target / binWidth).roundToInt().coerceIn(2, size / 2 - 2)
            val radius = maxOf(2, (centerBin * 0.08).roundToInt())
            val firstBin = maxOf(2, centerBin - radius)
            val lastBin = minOf(size / 2 - 2, centerBin + radius)
            var peakBin = firstBin
            var peakMagnitude = 0.0

            for (bin in firstBin..lastBin) {
                val magnitude = hypot(real[bin], imaginary[bin])
                if (magnitude > peakMagnitude) {
                    peakMagnitude = magnitude
                    peakBin = bin
                }
            }

            if (peakMagnitude < strongestMagnitude * 0.002) continue

            val left = ln(hypot(real[peakBin - 1], imaginary[peakBin - 1]) + 1e-12)
            val center = ln(peakMagnitude + 1e-12)
            val right = ln(hypot(real[peakBin + 1], imaginary[peakBin + 1]) + 1e-12)
            val denominator = left - 2.0 * center + right
            val offset = if (abs(denominator) > 1e-12) {
                (0.5 * (left - right) / denominator).coerceIn(-0.5, 0.5)
            } else {
                0.0
            }
            partials.add(
                PartialMeasurement(number, (peakBin + offset) * binWidth, peakMagnitude)
            )
        }

        if (partials.isEmpty()) return "Не удалось выделить обертоны"

        val baseFrequency = partials.firstOrNull { it.number == 1 }?.frequency ?: fundamental
        val bValues = partials.asSequence()
            .filter { it.number >= 2 }
            .mapNotNull { partial ->
                val harmonic = partial.number.toDouble()
                val ratioSquared = (partial.frequency / (harmonic * baseFrequency)).pow(2)
                val divisor = harmonic * harmonic - ratioSquared
                if (abs(divisor) < 1e-12) return@mapNotNull null
                val value = (ratioSquared - 1.0) / divisor
                value.takeIf { it.isFinite() && it in 0.0..0.02 }
            }
            .sorted()
            .toList()

        val bText = if (bValues.size >= 2) {
            val b = bValues[bValues.size / 2]
            String.format(Locale.US, "B ≈ %.5f", b)
        } else {
            "B: недостаточно чистого сигнала"
        }
        val partialText = partials.joinToString("   ") {
            String.format(Locale.US, "P%d %.1f Hz", it.number, it.frequency)
        }
        return "Обертоны: $partialText\nОценка негармоничности: $bText"
    }

    private fun fft(real: DoubleArray, imaginary: DoubleArray) {
        val size = real.size
        var reversed = 0

        for (index in 1 until size) {
            var bit = size shr 1
            while ((reversed and bit) != 0) {
                reversed = reversed xor bit
                bit = bit shr 1
            }
            reversed = reversed xor bit
            if (index < reversed) {
                val realValue = real[index]
                real[index] = real[reversed]
                real[reversed] = realValue
                val imaginaryValue = imaginary[index]
                imaginary[index] = imaginary[reversed]
                imaginary[reversed] = imaginaryValue
            }
        }

        var blockSize = 2
        while (blockSize <= size) {
            val angle = -2.0 * Math.PI / blockSize
            val stepReal = cos(angle)
            val stepImaginary = sin(angle)
            for (start in 0 until size step blockSize) {
                var weightReal = 1.0
                var weightImaginary = 0.0
                for (offset in 0 until blockSize / 2) {
                    val even = start + offset
                    val odd = even + blockSize / 2
                    val oddReal = real[odd] * weightReal - imaginary[odd] * weightImaginary
                    val oddImaginary = real[odd] * weightImaginary + imaginary[odd] * weightReal
                    real[odd] = real[even] - oddReal
                    imaginary[odd] = imaginary[even] - oddImaginary
                    real[even] += oddReal
                    imaginary[even] += oddImaginary

                    val nextWeightReal = weightReal * stepReal - weightImaginary * stepImaginary
                    weightImaginary = weightReal * stepImaginary + weightImaginary * stepReal
                    weightReal = nextWeightReal
                }
            }
            blockSize = blockSize shl 1
        }
    }

    private fun showPitch(frequency: Double) {
        val midi = (
            69 + 12 * ln(frequency / referenceA4) / ln(2.0)
        ).roundToInt()

        val targetFrequency =
            referenceA4 * 2.0.pow((midi - 69) / 12.0)

        val cents =
            1200.0 * ln(frequency / targetFrequency) / ln(2.0)

        val names = arrayOf(
            "C", "C♯", "D", "D♯", "E", "F",
            "F♯", "G", "G♯", "A", "A♯", "B"
        )

        val noteName = names[Math.floorMod(midi, 12)]
        val octave = Math.floorDiv(midi, 12) - 1

        noteView.text = "$noteName$octave"
        freqView.text = String.format(Locale.US, "%.2f Hz", frequency)
        centsView.text = String.format(Locale.US, "%+.1f cents", cents)
        meterView.setCents(cents)
    }

    override fun onDestroy() {
        running = false

        try {
            recorder?.stop()
        } catch (_: Exception) {
        }

        audioThread?.join(500)
        recorder?.release()
        recorder = null

        super.onDestroy()
    }
}


private class TuningMeterView(context: Context) : View(context) {
    private var cents = 0.0
    private var hasSignal = false

    private val scalePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun setCents(value: Double) {
        cents = value.coerceIn(-50.0, 50.0)
        hasSignal = true
        invalidate()
    }

    fun clear() {
        hasSignal = false
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val centerX = width / 2f
        val halfWidth = (width / 2f - dp(24f)).coerceAtLeast(dp(20f))
        val lineY = height * 0.55f
        scalePaint.strokeWidth = dp(8f)

        fun xAt(value: Double): Float =
            centerX + (value / 50.0 * halfWidth).toFloat()

        fun segment(from: Double, to: Double, color: Int) {
            scalePaint.color = color
            canvas.drawLine(xAt(from), lineY, xAt(to), lineY, scalePaint)
        }

        segment(-50.0, -15.0, Color.rgb(220, 70, 70))
        segment(-15.0, -5.0, Color.rgb(245, 180, 55))
        segment(-5.0, 5.0, Color.rgb(65, 190, 110))
        segment(5.0, 15.0, Color.rgb(245, 180, 55))
        segment(15.0, 50.0, Color.rgb(220, 70, 70))

        for (tick in listOf(-50.0, -25.0, 0.0, 25.0, 50.0)) {
            val major = tick == 0.0
            val tickLength = dp(if (major) 16f else 10f)
            tickPaint.color = Color.WHITE
            canvas.drawLine(
                xAt(tick),
                lineY - tickLength,
                xAt(tick),
                lineY + tickLength,
                tickPaint
            )
        }

        markerPaint.color = if (!hasSignal) {
            Color.LTGRAY
        } else {
            when {
                abs(cents) <= 5.0 -> Color.rgb(90, 255, 150)
                abs(cents) <= 15.0 -> Color.rgb(255, 205, 80)
                else -> Color.rgb(255, 100, 100)
            }
        }
        val markerX = if (hasSignal) xAt(cents) else centerX
        canvas.drawCircle(markerX, lineY, dp(10f), markerPaint)
    }

    private fun dp(value: Float): Float =
        value * resources.displayMetrics.density
}
