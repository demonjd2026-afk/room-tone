# Testing Room Tone

Room Tone runs on the PICO Emulator 6.3.0 (PICO OS 6). It has not been run on a headset.

## Install

With the emulator running and its bedroom scene visible:

```
adb install room-tone-0.1.0.apk
adb shell am start -n dev.roomtone.app/.LaunchActivity
```

Or from source, on a Mac with Android Studio's SDK installed: `tools/run.sh`.

In the emulator's toolbar, select the eye-and-hand tool (the first icon). With the look-around tool selected, clicks turn the camera and buttons do not respond.

## What to try

| Step | What to do | What you should see |
|---|---|---|
| 1 | Press **Read this room**, then **Allow** on the system prompt | The room's outline in cyan, a yellow speaker to the right with coloured sound paths, and three readings. In the emulator's bedroom: 7.0 m by 5.5 m, echo time about 0.77 s |
| 2 | Press **Hear this room** | Four claps as the room returns them, in stereo, louder in the right ear |
| 3 | Press **Design a treatment** | "Designing a layout for 16 panels…", then cyan panels on the walls and ceiling, each reading shown before and after, and four lines recording what the Proposer, Simulator and Critic did |
| 4 | Press **Compare the echo alone** | One clap's echo for the room now, a pause, then with the panels: only what arrives more than 50 ms after the clap, the part that blurs speech. The second is quieter and dies away sooner. **Now** and **With panels** play the full claps |
| 5 | Press **24** under Panels | A new design with 24 panels; the readings improve further |
| 6 | Point at a panel in the room and tap it | A red crossed frame at that spot, the panel moved elsewhere, and "You refused 1 spot" on the control panel, with **Undo** |
| 7 | Press a surface chip, for example **Ceiling** | The chip reads "Ceiling off", no panels remain on the ceiling, and flutter gets worse |
| 8 | Press and hold the yellow speaker, drag it sideways, release | The speaker follows the pointer; on release the paths, the readings and the design are worked out again |

| 9 | Press **Where to hang them** | A list of every panel's place: the wall, metres from a corner, metres up from the floor |
| 10 | Press the chip beside **Read again** (it reads "Plaster walls · Wood floor · Speech") and choose **Wood panelling** and **Carpet** | The room is read again and the echo time falls to about 0.44 s. Choose **Live music**: the design button goes, and the panel says there is nothing to hang, because the echo time is already at or below what music wants |
| 11 | Press **Check with a clap**, then **Listen for a clap**, allow the microphone, and clap once, sharply, about two metres from the computer | The echo time of the room you are sitting in, with a figure for each of five pitches. In the emulator the microphone is your computer's, so this is your own room, not the one on screen; the panel says so |
| 12 | Press **Use this measurement** | The room is read again with the model corrected to your clap: the echo time at the top becomes the measured one and the chip ends in "Corrected". **Stop using it** goes back |

Also worth trying: **Read again** beside the title starts over from the room as it is now. Moving the emulator's camera 40 cm or more and stopping makes the readings follow you. Resizing the control panel scales its contents. Refusing the permission prompt explains why it is needed and asks again on the next press.

## Without the emulator

The acoustics, the learned model and the three agents are plain Kotlin and run on any desktop:

```
./gradlew -PcoreOnly :core:test        # 51 tests
./gradlew -PcoreOnly :core:harness     # three agents against the plain physics search on 21 unseen rooms
./gradlew -PcoreOnly :core:ranking     # the learned model's ordering of layouts against the simulator
```

## Known limits

See the README. The main ones: the room is fitted as one box, wall materials are assumed, and in the one real room measured the uncorrected model was 2.3 times too high, which is what the clap check is for.
