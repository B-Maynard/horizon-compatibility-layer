// A VM can start only once in a process. Run each case in its own test binary invocation.
use horizon_java_bridge::{Actor, Bridge};
use std::{env, process::Command, time::Instant};

fn run(case: &str, jar: Option<&str>) -> String {
    let mut cmd = Command::new(env::current_exe().unwrap());
    cmd.args(["--exact", "child", "--ignored", "--nocapture"])
        .env("BRIDGE_TEST_CASE", case)
        .env(
            "TEST_CLAIM",
            "fedcba98-7654-3210-8123-456789abcdef minecraft:overworld 0 0",
        )
        .env_remove("HORIZON_JAVA_LISTENER")
        .env_remove("HORIZON_JAVA_TRACE")
        .env_remove("HORIZON_NEOFORGE_CLASSPATH");
    if let Some(jar) = jar {
        let build = Command::new("scripts/listener").arg(jar).output().unwrap();
        assert!(
            build.status.success(),
            "{}",
            String::from_utf8_lossy(&build.stderr)
        );
        cmd.env(
            "HORIZON_JAVA_LISTENER",
            String::from_utf8(build.stdout).unwrap().trim(),
        );
    } else {
        cmd.env("JAVA_HOME", "/missing-java").env("PATH", "");
    }
    let output = cmd.output().unwrap();
    let log = String::from_utf8_lossy(&output.stderr);
    eprint!("{log}");
    assert!(
        output.status.success(),
        "{}",
        String::from_utf8_lossy(&output.stdout)
    );
    log.into_owned()
}

#[test]
fn disabled_needs_no_java() {
    assert!(!run("disabled", None).contains("[java-bridge]"));
}

#[test]
fn exact_id_and_existing_veto() {
    let log = run("demo", Some("demo"));
    assert!(log.contains("ready ping=42"));
    assert!(log.contains("[java-bridge] stopped"));
}

#[test]
fn claim_checks_uuid_dimension_and_chunk_per_call() {
    let log = run("claims", Some("claims"));
    assert!(
        log.contains("[claims] Renamed fedcba98-7654-3210-8123-456789abcdef minecraft:overworld")
    );
    assert!(!log.contains("canceling break of"));
    assert!(log.contains("[java-bridge] stopped"));
}

#[test]
fn exception_cancels_once_and_next_call_succeeds() {
    let log = run("throwing", Some("throwing"));
    assert!(log.contains("intentional first callback failure"));
    assert!(log.contains("[java-bridge] stopped"));
}

#[test]
fn incompatible_jar_fails_during_startup() {
    let log = run("bad", Some("bad"));
    assert!(log.contains("cancelBreak"));
    assert!(!log.contains("ready ping"));
    assert!(log.contains("[java-bridge] stopped"));
}

#[test]
#[ignore = "subprocess entry point"]
fn child() {
    let Ok(case) = env::var("BRIDGE_TEST_CASE") else {
        return;
    };
    if case == "bad" {
        let err = Bridge::run(|_| panic!("invalid listener started")).unwrap_err();
        assert!(err.contains("cannot initialize"));
        return;
    }
    Bridge::run(|bridge| match case.as_str() {
        "disabled" => assert!(bridge.is_none()),
        "claims" => {
            let bridge = bridge.unwrap();
            let owner = Actor {
                uuid: 0xfedcba98_7654_3210_8123_456789abcdef,
                name: "Renamed",
                dimension: "minecraft:overworld",
                mode: 0,
                position: [15.5, -60., 4.5],
            };
            let visitor = Actor {
                uuid: owner.uuid ^ 1,
                ..owner
            };
            let denied =
                |actor, x, z| bridge.canceled_by("minecraft:stone", 1, [x, -60, z], false, actor);
            assert!(!denied(Some(owner), 15, 15));
            assert!(denied(Some(visitor), 15, 15));
            assert!(denied(None, 15, 15));
            assert!(!denied(
                Some(Actor {
                    dimension: "minecraft:the_nether",
                    ..visitor
                }),
                15,
                15
            ));
            for (x, z) in [(-1, 0), (0, -1), (16, 0), (0, 16)] {
                assert!(!denied(Some(visitor), x, z));
            }
            assert!(denied(Some(visitor), 0, 0));
            assert!(!denied(Some(owner), 0, 0));
        }
        "throwing" => {
            let bridge = bridge.unwrap();
            assert!(bridge.canceled("minecraft:stone", 1, [4, -60, 7], true));
            assert!(bridge.canceled("minecraft:stone", 1, [4, -60, 7], false));
            assert!(!bridge.canceled("minecraft:stone", 1, [4, -60, 7], false));
        }
        "demo" => {
            let bridge = bridge.unwrap();
            assert!(bridge.canceled("minecraft:stone", 1, [4, -60, 7], true));
            assert!(!bridge.canceled("minecraft:deepslate_diamond_ore", 1, [4, -60, 7], false));
            assert!(!bridge.canceled("mod:diamond_ore", 1, [4, -60, 7], false));
            std::thread::scope(|scope| {
                assert!(
                    scope
                        .spawn(|| bridge.canceled("minecraft:stone", 1, [4, -60, 7], false))
                        .join()
                        .unwrap()
                );
            });
            let mut ns = Vec::with_capacity(10000);
            for i in 0..11000 {
                let ore = i % 2 == 0;
                let id = if ore {
                    "minecraft:diamond_ore"
                } else {
                    "minecraft:stone"
                };
                let start = Instant::now();
                assert_eq!(bridge.canceled(id, 1, [4, -60, 7], false), ore);
                if i >= 1000 {
                    ns.push(start.elapsed().as_nanos());
                }
            }
            ns.sort_unstable();
            eprintln!("10000 decisions: median={}ns p95={}ns", ns[4999], ns[9499]);
        }
        _ => unreachable!(),
    })
    .unwrap();
}
