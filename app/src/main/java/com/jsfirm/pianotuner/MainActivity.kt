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
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.*

class MainActivity : Activity() {

    private lateinit var noteView: TextView
    private lateinit var freqView: TextView
    private lateinit var centsView: TextView
    private lateinit var statusView: TextView

    @Volatile private var running = false
    private var audioThread: Thread? = null
    private var recorder: AudioRecord? = null

    private val sampleRate = 44100
    private val frameSize = 8192

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 48, 32, 32)
            setBackgroundColor(Color.rgb(16, 18, 22))
        }

        root.addView(text("PIANO TUNER S25", 22f))

        noteView = text("—", 72f)
        freqView = text("0.00 Hz", 32f)
        centsView = text("0.0 cents", 26f)
        statusView = text("Ожидание микрофона", 16f)

        root.addView(noteView)
        root.addView(freqView)
        root.addView(centsView)
        root.addView(statusView)

        setContentView(root)

        checkMicrophonePermission()
    }

    private fun text(value: String, size: Float) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 20, 0, 20)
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
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        ) {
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

        val bufferSize = maxOf(minBuffer, frameSize * 2)

        try {
            recorder = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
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

                while (running) {
                    val count = recorder?.read(buffer, 0, frameSize) ?: -1

                    if (count == frameSize) {
                        val frequency = detectFrequency(buffer)

                        runOnUiThread {
                            if (frequency > 0) {
                                showPitch(frequency)
                                statusView.text = "Сигнал обнаружен"
                            } else {
                                statusView.text = "Слушаю звук..."
                            }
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
        for (v in data) mean += v.toDouble()
        mean /= size

        var energy = 0.0
        for (i in data.indices) {
            samples[i] = data[i].toDouble() - mean
            energy += samples[i] * samples[i]
        }

        if (energy / size < 10000.0) return 0.0

        val minLag = sampleRate / 2000
        val maxLag = sampleRate / 27

        var bestLag = 0
        var bestCorrelation = 0.0

        for (lag in minLag..maxLag) {
            var correlation = 0.0
            var energy1 = 0.0
            var energy2 = 0.0

            var i = 0
            while (i < size - lag) {
                val a = samples[i]
                val b = samples[i + lag]

                correlation += a * b
                energy1 += a * a
                energy2 += b * b

                i += 2
            }

            val denominator = sqrt(energy1 * energy2)
            if (denominator <= 0.0) continue

            val normalized = correlation / denominator

            if (normalized > bestCorrelation) {
                bestCorrelation = normalized
                bestLag = lag
            }
        }

        if (bestLag == 0 || bestCorrelation < 0.65) return 0.0

        return sampleRate.toDouble() / bestLag
    }

    private fun showPitch(frequency: Double) {
        val midi = (69 + 12 * ln(frequency / 440.0) / ln(2.0)).roundToInt()
        val targetFrequency = 440.0 * 2.0.pow((midi - 69) / 12.0)
        val cents = 1200.0 * ln(frequency / targetFrequency) / ln(2.0)

        val names = arrayOf(
            "C", "C♯", "D", "D♯", "E", "F",
            "F♯", "G", "G♯", "A", "A♯", "B"
        )

        val noteName = names[Math.floorMod(midi, 12)]
        val octave = Math.floorDiv(midi, 12) - 1

        noteView.text = "$noteName$octave"
        freqView.text = String.format("%.2f Hz", frequency)
        centsView.text = String.format("%+.1f cents", cents)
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
