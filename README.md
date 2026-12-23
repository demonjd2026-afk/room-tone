# Room Tone

[![License](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
![Platform](https://img.shields.io/badge/PICO%20OS-6-4d7fff)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF)
![Spatial SDK](https://img.shields.io/badge/PICO%20Spatial%20SDK-6.3.4-0B1020)
![Tests](https://img.shields.io/badge/core%20tests-51%20passing-3fb950)

Hear your room, then fix it. A PICO OS 6 spatial app where a design agent searches acoustic panel layouts for your real room with a learned model, verifies them with physics, and lets you hear the difference.

**Status: working prototype.** It runs on the PICO Emulator 6.3.0. It has not been run on a headset. It has been checked against one real room, where the uncorrected model was 2.3 times too high; see [Checked against a real room](#checked-against-a-real-room).

| Piece | State |
|---|---|
| `core`: room acoustics, room fitting, learned clarity model, three-agent design, clap measurement and correction. Plain Kotlin | 51 tests pass on a desktop JVM |
| `app`: reads the room, shows the sound paths, designs a layout, draws it on the walls, plays before and after | Runs on the PICO Emulator 6.3.0 |
| Demo video, packaged build | Not done |

## What it does

1. **Reads the room.** Planes the headset reports (57 in the emulator's bedroom, with labels such as wall, window, bed, curtain) are fitted to a box. The largest walls set the footprint, because the floor plane can run on under a wall into the next space. Windows and doors become areas to keep clear, as does wall hidden behind furniture; curtains, beds and furniture count as absorption. Where the floor carries on past a wall line and no wall was seen, the gap is treated as an opening.
2. **Says how it sounds where you stand.** The listener is the wearer, from the headset's own position. Echo time, speech clarity and flutter are shown, with the earliest sound paths from a speaker drawn in the room. Take hold of the speaker and carry it; the readings follow.
3. **Designs a treatment.** Three agents place 8, 16 or 24 absorbing panels, only on stretches of wall and ceiling the headset actually saw. Tap a surface on the panel, or a single panel in the room, to keep it clear, and they design again around it.
   It says where each panel hangs, in metres from a corner and from the floor, and takes panels away again if the room would end up deader than its purpose needs.
4. **Lets you hear it.** Four claps as the room returns them now, then with the panels, in stereo: each traced reflection arrives from its own side.
5. **Checks itself against a real clap.** Clap once and the microphone measures how long the echo really lasts, in five bands. One press corrects the model to that measurement, and the panels are then designed for the corrected room.

## How it fits together

![Architecture](docs/architecture.png)

## The acoustic model

- **Echo time** by the Arau-Puchades formula, which treats the three pairs of facing surfaces separately, so absorption crowded onto one pair counts for less than the same area spread out.
- **Speech clarity (C50)**: every reflection arriving within 60 ms of the direct sound is traced with image sources, any number of bounces, using the material at each point a path touches. Later sound is an even, fading field (Barron's revised theory).
- **Flutter**: how much of the facing surfaces around the listener is bare.

## The learned model

Tracing several hundred paths takes about 5 ms per layout on a desktop. A small ensemble stands in for it while searching:

- Five networks, two hidden layers of 48 units, each trained on its own resample of 66,000 layouts in 11,000 random rooms scored by the simulator above. 1,000 rooms were held out.
- They predict the correction to the classical clarity estimate from 43 cheap features (sizes, absorption per surface, the single and double bounces).
- On held-out rooms the classical estimate alone is off by 0.42 dB on average; the ensemble by 0.16 dB (0.45 dB at the 95th percentile).
- Asked to order 120 placements of the same 16 panels in a room, its rank agreement with the simulator is 0.82 (classical estimate: 0.30), at about 36 times the speed.
- Echo time and flutter are not learned; their formulas are already fast.

Weights are plain text in `core/src/main/resources` and run as ordinary Kotlin arithmetic, so nothing depends on a neural accelerator. Retrain with `./gradlew -PcoreOnly :core:dataset` then `python3 ml/train.py core/build/clarity-dataset.csv core/src/main/resources/dev/roomtone/core/clarity.txt`.

## The three agents

- **Proposer** searches about 2,900 layouts with the learned model. Where the five networks disagree, a layout is marked down.
- **Simulator** scores the Proposer's shortlist of 24 with the full physics.
- **Critic** rejects any layout that leaves the room worse on any measure, records how wrong the learned model was, and has the best three polished using physics alone. If the finished plan takes the room below the echo time its purpose calls for, the Critic removes panels until it does not.

Nothing is shown that the simulator has not scored. The record of each design (what was screened, checked, rejected) is shown in the app.

Against the plain physics search on 21 rooms neither had seen (`./gradlew -PcoreOnly :core:harness`), both judged by the simulator's score of the final plan, with the Critic's removal of surplus panels switched off so the two are like for like:

| | Three agents | Physics search |
|---|---|---|
| Better final plan | 9 rooms | 12 rooms |
| Mean score difference | -0.02 | |
| Mean time, desktop | 0.6 s | 2.1 s |
| Simulator runs per design | 101 | 941 |

So the agents reach the same quality in about a quarter of the time. They do not find better plans.

The emulator's bedroom is fitted as 7.05 m by 5.49 m, 3.29 m high. For a listener at the starting position and a speaker three metres away, 24 panels take the echo time from 0.77 s to 0.43 s and speech clarity from +2.6 dB to +7.5 dB (`SupportTest`).

The emulator's other scenes, from planes the app logged (`OtherRoomsTest`): the living room is fitted as the space the wearer stands in, 3.03 m high under its own ceiling, and 16 panels take it from 0.83 s to 0.54 s. The "Mesume" hall is 28 m by 29 m with a quarter of its ceiling open to the sky, which the fit finds; its echo time is 1.42 s.

## Checked against a real room

The model works from the room's shape and textbook absorption figures for each surface. To see what that is worth, one real room was measured: a furnished bedroom of about 3.6 m by 3.3 m, 2.9 m high, with a tiled floor, plaster walls, a wardrobe along one wall, a bed, a desk and thin curtains. Its size was estimated from a video, to about a third of a metre.

| | Echo time, speech bands |
|---|---|
| Model, from shape and surfaces alone | 0.70 s |
| Measured, mean of three claps (0.27, 0.31, 0.33 s) | 0.30 s |

The model was 2.3 times too high. The uncertainty in the room's size moves the prediction by about a quarter, not by half, so it does not explain the gap. The likelier reason is that a lived-in room absorbs far more than its bare surfaces: clothes, bedding, a full wardrobe, gaps. The three claps all overloaded the laptop microphone, so each is approximate, but they agree to within 0.06 s.

Two things follow. Uncorrected echo times shown by the app, including those quoted for the emulator's rooms in this README, should be read as upper estimates. And the app does not rely on them when a measurement is available: **Check with a clap** records one clap, finds the echo time in five octave bands by backward integration of the decay (the integrated impulse response method of ISO 3382, fitted from -5 to -25 dB, or to -15 dB when the clap is not far enough above the room's noise), and **Use this measurement** adds whatever absorption is missing in each band so that the model matches. Clarity and the panel design are then worked out from the corrected room.

The room and its three claps are kept as a test (`RealRoomTest`), which holds the 2.3 on record and checks that the correction brings every band to the measurement. `DecayTest` feeds the measurement recordings with a known echo time (0.3, 0.6 and 1.0 s) and checks it is recovered to within 8%.

In the emulator the microphone is the computer's, so it hears the room the computer is in, not the room on screen. The app says so on that page. On a headset the two are the same room.

## Known limits

- The model is an engineering approximation. It has been checked against textbook cases and one real room, where it needed correcting by a factor of 2.3. One room is not a validation.
- The clap measurement uses a hand clap and whatever microphone the device has. It is not a calibrated measurement: a clap is weak below 250 Hz, and a loud one overloads the microphone.
- The headset reports shape and label, not material. The user says what the walls and floor are (plaster, brick, glass or wood panelling; wood, tile or carpet) and what the room is for (speech, live music, home cinema); the ceiling is taken to be plaster and furniture absorption uses typical figures. Predicted values are a guide.
- Rooms are fitted as one box. An L-shaped room loses its smaller arm, and sloped ceilings are ignored. An opening into another space is assumed to return half the sound that reaches it; the space beyond is not modelled.
- The sound covers five octave bands (250 Hz to 4 kHz) and places reflections left or right by arrival time and level. It is not a measured head, so nothing sounds above or behind, and flutter echo is not rendered.
- The learned model was trained on random box rooms. A room unlike those will widen its error; the simulator's check is what guards against that.

## Run

Core tests, no Android SDK needed:

```
./gradlew -PcoreOnly :core:test
```

On the emulator: start the PICO Emulator, then

```
tools/run.sh
```

Step-by-step checks for a tester are in [docs/TESTING.md](docs/TESTING.md).

## License

See [LICENSE](LICENSE).
