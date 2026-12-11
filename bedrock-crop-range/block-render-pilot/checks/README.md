# Pilot precondition checks

These scripts are **read-only against the server**. They only read:

- `plugins/CraftEngine/resources/dumplings_delight/configuration/crops_entity.yml`
- `plugins/Geyser-Spigot/extensions/craftengine/data/craftengine.cedata` (`craftengine/blocks.json`)
- `plugins/Geyser-Spigot/extensions/craftengine/cache/client.mcpack`

They write only `../out/*.json` inside this pilot directory.

## Run

Windows PowerShell 5.1 is blocked by the default execution policy on this host, so use:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\checks\Run-All.ps1
```

Expected result on the current server: exit code **3**, `pilotAllowed=false`. This is not a script failure; it means the block-render pilot is blocked and the display-entity path must be kept.

Individual checks:

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\checks\Check-StageIdentity.ps1
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\checks\Check-MappingSafety.ps1
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\checks\Check-UpgradeFallback.ps1
```

## What each check proves

- `Check-StageIdentity.ps1`
  - Server-side: exactly 8 ages (0..7), 8 distinct renderer item IDs, each renderer ID matching its age.
  - Bedrock plan: exactly 1 world block entry for the crop, 16 opaque server-state IDs, no `age` metadata in the plan.
  - `blockRenderReady=false` because 8 stages collapse into 1 Bedrock block.
- `Check-MappingSafety.ps1`
  - Builds `out/baseline.json` on first run (or with `-WriteBaseline`).
  - Verifies every target server-state ID has exactly one owner and no collision with other entries.
  - Verifies all non-target entries (names, Java states, geometry, materials, sorted server-state IDs) hash to the same value as the baseline.
  - `mappingSafe=true` only means "safe for the observed plan"; it does not make the plan stable across upgrades.
- `Check-UpgradeFallback.ps1`
  - Compares the plan format, target entry, target IDs, non-target hash, renderer stages, Bedrock mapping readiness, and world-block assets.
  - `upgradeCompatible=false` means any future candidate must default to off / keep the current display entities.
- `Run-All.ps1`
  - Runs all three and writes `out/summary.json`; exits 3 if the pilot is blocked.

## Baseline policy

`out/baseline.json` is generated from the current server plan. It is a diagnostic fingerprint, not a promise of stability. A CE/Geyser upgrade that changes any target state ID, plan format, target entry name, or any non-target entry must be treated as incompatible; the pilot must stay disabled and the display-entity path must remain.