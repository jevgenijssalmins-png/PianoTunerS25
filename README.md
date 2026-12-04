# Piano Tuner S25 — Alpha 0.1

Target device: Samsung Galaxy S25 Edge.

## Current foundation
- Android app module, compile/target SDK 36
- Kotlin
- Native C++17 module
- Oboe 1.11.0 for low-latency audio path
- microphone permission and diagnostic UI
- project namespace: com.jsfirm.pianotuner

## DSP roadmap
1. Realtime microphone capture
2. FFT + windowing
3. Frequency estimation with sub-bin interpolation
4. A0–C8 note tracking
5. cents deviation
6. partial tracking
7. inharmonicity coefficient B
8. individual tuning curve
9. temperament engine
10. pitch raise / overpull
11. instrument profiles

## Build
Open this directory in Android Studio Rabbit 2 / AGP 9.5.x or a compatible version.
Then Sync Project and run on the S25 Edge with USB debugging enabled.
