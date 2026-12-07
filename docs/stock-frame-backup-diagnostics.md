# Stock chart item frames and 7-Zip failure diagnostics

Based on GitHub main `a3131040034fd4f987e9d007c3cd6091f6c1707a4704ee13c70759715188baf1`.
The two existing `fix/stock-chart-cutting-board` commits (`5db61d9`, `f4e7215`) are preserved as cherry-picks; their branch is unchanged.

## Behavior

- Item-frame and glow-item-frame interactions reject only a filled map with the existing `dogservercore:stock_chart_tool` BYTE marker in the event's hand. Main/off-hand and at-entity events are covered. Ordinary maps, display names, unrelated markers, other entities, and the existing held-slot cleanup retain their behavior.
- Every nonzero 7-Zip compression or verification exit is still rejected. The archive remains `.part` until both stages succeed; a failed rename also remains a publication failure.
- A failed run replaces `data/backup/last-7zip-failure.log` under Core's data directory. It records the stage, failure/cause, and the last bounded process output. The file is capped at 64 KiB; raw output is never spooled to disk. The supplied password is redacted across read boundaries before output enters the retained buffer or file. Passwords remain on stdin, never command arguments.
- Successful runs retain the most recent failure for diagnosis. Start failures, timeout, interruption, nested preparation errors, and diagnostic-write errors preserve a useful sanitized error. Cleanup tries both temporary paths and does not replace the original failure. An undeletable partial file can remain unpublished; its cleanup error is suppressed on the primary error.
- No change to executable discovery/permissions, production configuration, packet dispatch, Matrix, or menu-clearing behavior.

## Validation

`check :plugin-runtime:check dogServerCoreJar` passed offline with JDK 25 and the repository's pinned compile dependencies.

- `stockChartFrameRegression`: 37 assertions using real Bukkit event classes and synthetic players/inventories. Includes both hands, both frame types, at-entity events, ordinary maps/wrong markers, existing cutting-board predicates, and held-slot cleanup.
- `sevenZipProcessRegression`: 24 assertions with actual Java child processes. Includes nonzero exits, >2 MiB output, UTF-8 passwords, bounded/redacted output, startup/timeout/interruption, nested causes, diagnostic-write failure, and retaining the latest failure.
- `backupArchiveRegression`: 36 assertions through `BackupOptions.archive`. Real Windows 7-Zip created and tested plain ZIP, encrypted ZIP, and encrypted 7z archives. A C# executable compiled from the test fixture forced compression/verification exit 1 and an undeletable partial path; failures published no archive and left older backups unchanged. A later valid backup succeeded and retained the previous failure log.
- Existing menu, stock forms/views, buyback, CraftEngine crop-chain, and chunk recovery/edit/prune regressions passed. Source/dependency boundary and Zip4j checks passed. Existing deprecation/native-access warnings remain.

The archive integration test requires Windows 7-Zip (`C:/Program Files/7-Zip/7z.exe`, overridable with `dogcore.test.7zip`) and the .NET Framework C# compiler. All fixture binaries/logs/archives are generated under ignored build directories, never committed. Tests use only generated data, no server data.

No Minecraft server or Java/Bedrock client was started. Actual Paper/CraftEngine event ordering and Linux `7zz` are not validated by these tests. The earlier production permission error / exit 1 cannot be diagnosed retroactively because its output was not retained.

## Home Tab compatibility

This follow-up restores the already accepted Home Tab behavior from the locally installed 33908c1024a599c00faf8fe1870ecc3f8d30ca6c0005b1e538fd1c1a6e52e2f6 package (SHA-256 matches the earlier production readback). Its two home classes are the only class-content differences versus the earlier 1271ea03 RC2. The restored Java source was rebuilt together with the backup diagnostics and stock-chart fixes; the full javap instruction listings for HomeCommandBridge and PersonalHomes match the accepted artifact after normalizing constant pool indexes and instruction positions. The command execution path and home label storage are unchanged.

Offline JDK 25 Gradle check, plugin-runtime check, and dogServerCoreJar all passed. The combined artifact was not installed or tested live; Linux 7zz and the earlier production backup failure remain unverified.
