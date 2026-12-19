# Room Tone

Hear your room, then fix it. A PICO OS 6 spatial app where a design agent searches acoustic panel layouts for your real room, verifies them with physics, and lets you hear the difference.

**Status: early.** The physics core and the room reading work. The agent, the audio and the interface are not built.

| Piece | State |
|---|---|
| `core`: room acoustics, room fitting and layout search, plain Kotlin | Written, 19 tests pass on a desktop JVM |
| `app`: spike that reads the room's planes and plays a sound | Runs on the PICO Emulator 6.3.0: 57 labelled planes read, permission prompt shown, sound heard |
| Learned surrogate model, multi-agent loop, audible before and after, interface | Not started |

## What the core does

- **Reads the room.** Planes reported by the headset become a box-shaped room: the floor gives the footprint, the main ceiling the height. Windows and doors become keep-clear areas; curtains, beds and furniture count as absorption.
- **Reverberation time** per octave band from the Sabine and Eyring formulas.
- **Speech clarity (C50)** from a hybrid model: the direct sound and the six single-bounce paths are traced exactly with image sources; later sound is treated as a diffuse field decaying at the Eyring rate.
- **Flutter echo** between facing hard surfaces around the listener, falling in proportion to how much of either surface is covered.
- **Layout search**: an evolutionary search over panel positions under a budget, with areas kept clear. The same seed gives the same plan.

The emulator's bedroom, as captured by the spike (9.84 m by 5.81 m, 3.29 m high), six panels:

| | Reverberation time | Speech clarity | Flutter |
|---|---|---|---|
| Untreated | 1.57 s | -2.4 dB | 0.96 |
| Best plan found | 1.27 s | -1.2 dB | 0.80 |

Regenerate with `./gradlew -PcoreOnly :core:test` and read the `REPORT` lines in `core/build/test-results`.

## Known limits

- The model is an engineering approximation checked against textbook cases, not against measured rooms.
- The headset reports shape and label, not material. Walls are assumed to be plaster and the floor wood; furniture absorption uses typical figures. Predicted times are therefore indicative only.
- Rooms are fitted as boxes. Alcoves and sloped ceilings are ignored.
- The search still gains little over a random start, and its best plans are near-identical. The score needs stronger placement terms before a learned model is worth adding.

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
