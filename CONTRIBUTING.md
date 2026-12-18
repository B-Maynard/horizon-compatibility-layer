# Development checks

Contribute only work you can provide under the [project license](README.md#license)
(`LGPL-3.0-or-later`). Identify any third-party material and its terms.
Do not include game files, mods, pack archives, worlds, logs, credentials or
local build caches in a patch. For security issues, use [private reporting](SECURITY.md).

## Quick checks on Linux

From a clean checkout with Python 3.12+, a JDK 25 (`JAVA_HOME` and
`$JAVA_HOME/bin` on `PATH`), Rust/Cargo with rustfmt and Clippy:

```sh
python3 -m unittest discover -s tests
./install.sh --help
cargo fmt --check
cargo clippy --locked --all-targets -- -D warnings
cargo test --locked --release -- --test-threads=1
```

The Rust tests use a JVM subprocess. Ignored NeoForge fixtures do not run
in this suite. For the native crate, first fetch the pinned Horizon source:

```sh
scripts/checkout
cargo fmt --manifest-path native/Cargo.toml --check
cargo clippy --locked --manifest-path native/Cargo.toml --all-targets -- -D warnings
cargo test --locked --manifest-path native/Cargo.toml
```

For binding changes, [prepare the upstream build](README.md#prepare-a-new-checkout)
before `python3 scripts/generate.py --check`. Use `--api PATH` if multiple
vocabulary builds are present. Change the mapping and regenerate both
sides rather than editing generated files manually.

## Compatibility changes

Keep mod JARs unchanged. Compare against stock NeoForge with the same
pack, loader, JVM and disposable save. Report which modes you exercised,
what changed and whether an error also occurs on stock. See the
[pack tests](docs/compatibility.md) and [terrain tests](docs/native-terrain.md).
For installer changes, check backup, migration and revert on copies, not
a live server. Report the OS and any Windows or Linux checks not run.
