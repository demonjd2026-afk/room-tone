# Room Tone

Hear your room, then fix it. A PICO OS 6 spatial app where a design agent searches acoustic panel layouts for your real room, verifies them with physics, and lets you hear the difference.

**Status: early.** Two pieces exist. The rest is planned, not built.

| Piece | State |
|---|---|
| `core`: room acoustics model and layout search, plain Kotlin | Written, 13 tests pass on a desktop JVM |
| `app`: feasibility spike that lists the room's planes and plays a sound | Written, not yet compiled or run on the PICO Emulator |
| Learned surrogate model, multi-agent loop, audible before and after, interface | Not started |

## What the core does

- **Reverberation time** per octave band from the Sabine and Eyring formulas.
- **Speech clarity (C50)** from a hybrid model: the direct sound and the six single-bounce paths are traced exactly with image sources; later sound is treated as a diffuse field decaying at the Eyring rate.
- **Flutter echo** between facing bare walls at the listener's position.
- **Layout search**: an evolutionary search over panel positions under a budget, with areas the user wants kept clear. The same seed gives the same plan.

A worked example (5 m by 4 m room, 3 m high, gypsum walls, wood floor, six panels, a window kept clear):

| | Reverberation time | Speech clarity |
|---|---|---|
| Untreated | 1.99 s | -3.8 dB |
| Best plan found | 1.03 s | -0.2 dB |

Regenerate it with `./gradlew -PcoreOnly :core:test` and read the `REPORT` lines in `core/build/test-results`.

## Known limits

- The model is an engineering approximation checked against textbook cases, not against measured rooms. Material figures are typical values.
- Rooms are boxes. Real rooms from plane detection will need more general geometry.
- With the current score, total absorption dominates: many layouts score the same, the search improves little over a random start, and it does not yet break flutter echo. The score needs terms that depend on where a panel sits.

## Run

Core tests, no Android SDK needed:

```
./gradlew -PcoreOnly :core:test
```

Emulator spike:

```
./gradlew :app:installDebug
adb shell am start -n dev.roomtone.app/.LaunchActivity
adb logcat -s RoomTone
```

Press "1. Read the room", then "Play a clap".

## License

See [LICENSE](LICENSE).
