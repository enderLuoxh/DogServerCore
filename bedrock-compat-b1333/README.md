# Bedrock compatibility extensions for Geyser b1333

This standalone maintenance archive is not part of the DogServerCore Gradle build. It contains only the two authored replacement classes, a local build recipe, and offline/test-instance probes. No vendor originals, JARs, player data, credentials, maps, logs, or resource packs are committed.

## What changed

- `Cracks.java` lets Geyser b1328/b1333 own modern break progress and avoids applying the legacy cast/rewrite to that progress type. It retains the b1318 legacy correction.
- `GeyserSoundMappings.java` adapts CraftEngine's Geyser-side registry keys and sound mapping construction to the b1328/b1333 API. It replaces only the specified class in the owner's licensed local extension JAR.

## Build on an isolated Windows workspace

Use PowerShell 7 and the Java 25 compiler. Run `Build-Windows.ps1` with `-JdkBin`, `-Geyser1318`, `-Geyser1328`, `-PapersDelightCompatBase`, `-CraftEngineExtensionBase`, `-LibrariesRoot` (local Paper 26.3 instance's libraries only), and a new `-OutputDirectory`. All inputs are local, separately acquired files; the script verifies the four exact baseline hashes before building and does not touch an installed instance. Compile the Cracks class against b1318 to preserve linkage of the legacy branch. Compile the sound adapter against b1328; the output suffix does not limit it to that version.

The script was tested on Java 25: it rebuilt both JARs with the same per-entry payload SHA-256 as the tested delivery candidates. ZIP packing/entry order differ, so whole-archive hashes can differ. For identifying the already-tested delivery artifacts only:

| File | SHA-256 |
|---|---|
| Geyser 2.12.2-b1333 official, unpatched | `619df9192645e3a79f4f5444495f3feb8800224085c101e1f423e7ee7ce30dc7` |
| PapersDelightCompat-1.0.0-local.jar | `9fbdf1d0b4b1370a52e13c54119792cfbc90765fdb5a303bfdffa124716bca91` |
| craft-engine-geyser-extension-26.11-b1328.jar | `c13521a9effb51c474672350cffc203230385f4770688486550244363a019b5d` |

## Review / tests

- `test/Mining.java`: compile against the patched PD extension and Geyser b1328 or b1333, Mockito 5.20 plus Byte Buddy and Objenesis, and the Paper libraries. Run its main class with the same classpath, Mockito as `-javaagent`, and a temporary output directory as the sole argument. It uses the real Geyser Java block-destruction translator and packet writer with a mocked session. An independent b1333 run passed 64 scenarios / 261 forwarded packets.
- `test/Legacy.java`: same method with b1318, this probe instead, and a distinct temporary output directory.
- `test/SoundProbe.java`: in a disposable Paper + Geyser instance only, compile against b1333 and Paper libraries. Package the probe with its `test/extension.yml` and a locally generated `local-fixture.tsv`: for each `events` and then `aliases` entry in `craftengine/sounds.json` inside the licensed `craftengine.cedata`, emit three tab-separated columns (section, key, value). On Geyser post-initialize the test checks the cabinet mapping, aliases, and Bedrock encode/decode. The tested local pack passed 20 events, 56 aliases and 100 round trips; this does not itself prove client playback.

Before any real rollout, back up the prior Geyser and both prior extension JARs, confirm exact baseline/version, and keep only one active JAR per extension ID. Test login, native crack progress/reset and audible custom playback in a real Bedrock client. The previously exercised b1333 → b1328 rollback retained both patched extensions; restoring the pre-maintenance state instead requires the original backed-up trio. Keep test probes off production.
