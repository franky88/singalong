# FluidSynth and GeneralUser GS

The Android build dynamically links FluidSynth 2.6.2 (LGPL 2.1 or later). CMake builds the library from the unmodified [FluidSynth source archive](https://github.com/FluidSynth/fluidsynth/tree/v2.6.2) and its [pinned GCEM dependency](https://github.com/kthohr/gcem/tree/012ae73c6d0a2cb09ffe86475f5c6fba3926e200). Both archives include their license files. The regular Gradle build uses the local archives and produces a separate `libfluidsynth.so` for each supported ABI. To use a modified FluidSynth, replace its source archive with one retaining the same top-level directory and rebuild the APK. SingAlong uses Oboe for output, with FluidSynth's device drivers and optional compressed sample support disabled.

| Source archive | SHA-256 |
| --- | --- |
| `fluidsynth-2.6.2.zip` | `67386bba40ccba514025982e6639c1678dfc6726b26dd21a12b983f1c3d4aeb6` |
| `gcem-012ae73.zip` | `28159274c54e9640354852e172d10d88eb159f4e7f2fea42edbcd20105ed3526` |

The bundled `generaluser_gs.sf2` comes from S. Christian Collins's [GeneralUser GS repository](https://github.com/mrbumpy409/GeneralUser-GS/tree/684543d5e5efaef08d02be50dcda8d552478fa60). The published file identifies itself internally as GeneralUser GS 2.0.3 BETA. Its bytes are unmodified and have SHA-256 `9575028c7a1f589f5770fccc8cff2734566af40cd26ed836944e9a5152688cfe`. The app includes both the FluidSynth and GeneralUser GS license texts.
