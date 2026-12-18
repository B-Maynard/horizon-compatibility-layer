# Component origins and licensing

The project's original work is licensed under [LGPL-3.0-or-later](README.md#license).
This does not change the terms of third-party material or withdraw earlier
MIT grants. Through revision `2f73180`, the `java/context` adapter and the
`claimprobe`, `itemprobe`, `needsplayer` and `oreguard` test fixtures
identified their license as MIT. That earlier designation did not cover
the repository as a whole.

## Horizon

[versions.env](versions.env) pins
[Horizon `0e83be0`](https://github.com/horizon-rust/horizon/tree/0e83be024f6e44dc83ef86eb53c0f97baada063b).
The managed installer applies [the supervisor patch](patches/managed-server.patch).
The experimental JNI build uses [the engine patch](patches/horizon.patch).
Both include upstream context. The optional [native library](native/Cargo.toml)
depends on Horizon's `horizon-simd`. Do not treat these as unrelated
standalone components when reviewing a release.

At this revision [Horizon describes its licensing](https://github.com/horizon-rust/horizon/blob/0e83be024f6e44dc83ef86eb53c0f97baada063b/README.md#L90)
as LGPL-3.0-or-later for its original work, with earlier MIT material also
available under [its original MIT terms](LICENSES/Horizon-MIT.txt). See the upstream [license](https://github.com/horizon-rust/horizon/blob/0e83be024f6e44dc83ef86eb53c0f97baada063b/LICENSE),
[additional license texts](https://github.com/horizon-rust/horizon/tree/0e83be024f6e44dc83ef86eb53c0f97baada063b/LICENSES)
and [dependency notices](https://github.com/horizon-rust/horizon/blob/0e83be024f6e44dc83ef86eb53c0f97baada063b/THIRD_PARTY_NOTICES.md).

## Game, packs and tools

- Minecraft and its assets are not included. See the [Minecraft EULA](https://www.minecraft.net/en-us/eula)
  and [usage guidelines](https://www.minecraft.net/en-us/usage-guidelines).
- NeoForge, FTB Evolution 2, All the Mods 11 and individual mods have
  separate terms. The [target](targets/ftb-evolution-2.json) and
  [compatibility reports](exports/) describe tested inputs, not a pack
  distribution. Do not attach game files, client caches, mod JARs or
  server packs to a source release.
- Toolchains, Java runtimes, installer dependencies and Rust crates are
  separately sourced. See [bootstrap tools](scripts/portable_tools.py),
  [installer](scripts/install_evolution.py), [supervisor build](scripts/build_supervisor.py)
  and the [bridge](Cargo.lock) and [native](native/Cargo.lock) lockfiles.

## Before distributing

Retain applicable notices and license texts. Verify the origins and terms
of additional code, patches, generated files, fixtures and exported data.
Review corresponding-source and other distribution requirements separately
for modified upstream code and any binary release. This inventory isn't a
complete notice bundle for an installed server.
