package com.jsfirm.pianotuner

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Process
import android.graphics.Color
import android.view.Gravity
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
    private lateinit var statusView: TextView
    private lateinit var calibrationView: TextView

    @Volatile private var running = false
    private var recorder: AudioRecord? = null
    private var audioThread: Thread? = null

    private val sampleRate = 44100
    private val frameSize = 8192

    private var referenceA4Tenths = 4400
    private val referenceA4: Double
        get() = referenceA4Tenths / 10.0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        referenceA4Tenths = getSharedPreferences(
            "piano_tuner_settings",
            MODE_PRIVATE
        ).getInt("reference_a4_tenths", 4400).coerceIn(4380, 4420)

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

        root.addView(noteView)
        root.addView(freqView)
        root.addView(centsView)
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

        controls.addView(
            plusButton,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )

        root.addView(controls)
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
            .coerceIn(4380, 4420)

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

                while (running) {
                    val count = recorder?.read(buffer, 0, frameSize) ?: -1

                    if (count != frameSize) continue

                    val frequency = detectFrequency(buffer)

                    if (frequency > 0.0) {
                        val previous = history.toList()

                        val median = if (previous.isNotEmpty()) {
                            previous.sorted()[previous.size / 2]
                        } else {
                            frequency
                        }

                        if (history.isEmpty() ||
                            abs(1200.0 * ln(frequency / median) / ln(2.0)) < 100.0) {

                            history.addLast(frequency)

                            if (history.size > 5) {
                                history.removeFirst()
                            }

                            val sorted = history.sorted()
                            val stableFrequency = sorted[sorted.size / 2]

                            val now = System.currentTimeMillis()

                            if (now - lastUpdate >= 100) {
                                lastUpdate = now

                                runOnUiThread {
                                    showPitch(stableFrequency)
                                    statusView.text = "Сигнал обнаружен"
                                }
                            }
                        }
                    } else if (history.isEmpty()) {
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
