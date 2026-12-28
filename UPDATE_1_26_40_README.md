# WClient 1.26.40+ Update Patch

## What Changed
- `relay/build.gradle.kts` — Switched from vendored `v898` `:relay:Protocol:*` subprojects to `org.cloudburstmc.protocol:bedrock-connection:3.0.0.Beta14-SNAPSHOT` (excluding `netty-transport-raknet` to avoid duplicate classes with `:relay:Network:transport-raknet`).
- `CodecRegistry.kt` — Enforced `MIN_SUPPORTED_PROTOCOL = 2168` (`1.26.40`), registered `1.26.40+` codecs (`2168`, `2169`, `2193`, `2225`, `2259`), and fixed the descending-order fallback bug (`findLast` -> `firstOrNull`).
- `VersionDetector.kt` — Updated supported version ranges to `1.26.40` – `1.26.70` only.
- `AutoCodecPacketListener.kt` — Rejects clients older than `1.26.40` (`protocol < 2168`) with an `"Update required!"` disconnect message, and stops forcing legacy `v729` inventory serializers on `1.26.40+`.

## Apply in Termux
```bash
cd ~/wclient
unzip -o ~/storage/downloads/WClient-1.26.40-Update-Patch.zip -d .
git add -A
git commit -m "Update WClient protocol to 1.26.40+ and block older clients"
git push origin update-26-30
```
