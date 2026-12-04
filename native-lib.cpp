#include <jni.h>
#include <cmath>

extern "C" JNIEXPORT jdouble JNICALL
Java_com_jsfirm_pianotuner_MainActivityKt_frequencyFromBin(JNIEnv*, jclass, jint bin, jint fftSize, jint sampleRate) {
    return (static_cast<double>(bin) * sampleRate) / fftSize;
}

// DSP core will be added next: windowing -> FFT -> peak interpolation ->
// fundamental tracking -> partial tracking -> inharmonicity estimation.
