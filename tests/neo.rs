//! Run via scripts/test-neo or scripts/test-ftb so that FML gets its own game directory.
use horizon_java_bridge::Bridge;

#[test]
#[ignore = "requires the local NeoForge installation and mod fixture"]
fn real_loader_without_a_java_server() {
    Bridge::run(|bridge| {
        let bridge = bridge.unwrap();
        let pos = [4, -60, 7];
        assert!(bridge.canceled("minecraft:diamond_ore", 6863, pos, false));
        assert!(!bridge.canceled("minecraft:stone", 1, pos, false));
        // A mismatched registry must not silently resolve the wrong block.
        assert!(bridge.canceled("minecraft:stone", 6863, pos, false));
        // Raw ID 27 means bamboo planks in 26.1.2. Poplar has no equivalent there.
        let older = std::env::var("HORIZON_TARGET").unwrap() == "26.1.2";
        assert_eq!(
            bridge.canceled("minecraft:poplar_planks", 27, pos, false),
            older
        );
        assert!(!bridge.canceled("minecraft:bamboo_planks", 28, pos, false));
        assert!(bridge.canceled("minecraft:stone", u32::MAX, pos, false));
        assert!(!bridge.canceled("minecraft:stone", 1, pos, false));
    })
    .unwrap();
}

#[test]
#[ignore = "requires the unsupported player fixture in a separate game directory"]
fn player_access_is_rejected_at_startup() {
    let error = Bridge::run(|_| panic!("unsupported mod was allowed to start")).unwrap_err();
    assert!(error.contains("listener startup failed"), "{error}");
}

#[test]
#[ignore = "requires the FTB Library and Teams fixtures"]
fn ftb_dependencies() {
    Bridge::run(|bridge| {
        let bridge = bridge.unwrap();
        assert!(!bridge.canceled("minecraft:stone", 1, [4, -60, 7], false));
    })
    .unwrap();
}

#[test]
#[ignore = "requires the FTB Chunks fixture and dependencies"]
fn ftb_claims_require_server_context() {
    let error = Bridge::run(|_| panic!("unsupported claim protection was accepted")).unwrap_err();
    assert!(error.contains("listener startup failed"), "{error}");
}

#[test]
#[ignore = "requires the pinned context profile and a saved personal claim"]
fn personal_claim() {
    use horizon_java_bridge::Actor;
    Bridge::run(|bridge| {
        let bridge = bridge.unwrap();
        for (name, uuid, visitor) in [
            ("Visitor", 0xfa7b85cc_1229_3450_911b_6c762bf79a36, true),
            ("Owner", 0xe07dc330_cb9f_34d0_b06c_7bb7282b33c4, false),
        ] {
            let actor = Actor {
                uuid,
                name,
                dimension: "minecraft:overworld",
                mode: 0,
                position: [15.5, -60., 4.5],
            };
            bridge.login(actor);
            assert!(bridge.player_command(actor, "list").is_none());
            assert!(bridge.player_command(actor, "ftbchunks info").is_some());
            for x in [15, 16] {
                let denied =
                    bridge.canceled_by("minecraft:stone", 1, [x, -60, 7], false, Some(actor));
                assert_eq!(denied, visitor && x == 15, "{name} {x}");
            }
            bridge.logout(uuid);
            assert!(bridge.canceled_by("minecraft:stone", 1, [16, -60, 7], false, Some(actor)));
        }
    })
    .unwrap();
}

#[test]
#[ignore = "requires the pinned context profile with no saved teams"]
fn change_claim() {
    use horizon_java_bridge::Actor;
    Bridge::run(|bridge| {
        let bridge = bridge.unwrap();
        let owner = Actor {
            uuid: 0xe07dc330_cb9f_34d0_b06c_7bb7282b33c4,
            name: "Owner",
            dimension: "minecraft:overworld",
            mode: 0,
            position: [15.5, -60., 4.5],
        };
        let visitor = Actor {
            uuid: 0xfa7b85cc_1229_3450_911b_6c762bf79a36,
            name: "Visitor",
            ..owner
        };
        let denied =
            |actor, x| bridge.canceled_by("minecraft:stone", 1, [x, -60, 7], false, Some(actor));
        bridge.login(owner);
        bridge.login(visitor);
        assert!(!denied(visitor, 15));
        assert!(bridge.player_command(visitor, "ftbchunks admin").is_none());
        for (command, protected) in [("claim", true), ("unclaim", false), ("claim", true)] {
            let reply = bridge
                .player_command(owner, &format!("ftbchunks {command}"))
                .unwrap();
            assert!(!reply.is_empty());
            assert_eq!(denied(visitor, 15), protected);
            assert!(!denied(owner, 15));
            assert!(!denied(visitor, 16));
        }
        bridge.logout(owner.uuid);
        bridge.logout(visitor.uuid);
    })
    .unwrap();
}

#[test]
#[ignore = "requires the pinned context profile and a fresh team store"]
fn party_claim() {
    use horizon_java_bridge::Actor;
    Bridge::run(|bridge| {
        let bridge = bridge.unwrap();
        let owner = Actor {
            uuid: 0xe07dc330_cb9f_34d0_b06c_7bb7282b33c4,
            name: "Owner",
            dimension: "minecraft:overworld",
            mode: 0,
            position: [15.5, -60., 4.5],
        };
        let visitor = Actor {
            uuid: 0xfa7b85cc_1229_3450_911b_6c762bf79a36,
            name: "Visitor",
            ..owner
        };
        let denied =
            || bridge.canceled_by("minecraft:stone", 1, [15, -60, 7], false, Some(visitor));
        bridge.login(owner);
        bridge.login(visitor);
        for (actor, command, expect) in [
            (owner, "ftbteams party create HorizonTest", false),
            (owner, "ftbchunks claim", true),
            (owner, "ftbteams party invite Visitor", true),
            (visitor, "ftbteams party join Owner", false),
            (visitor, "ftbteams party leave", true),
        ] {
            let result = bridge.player_command(actor, command);
            assert!(result.is_some());
            assert_eq!(denied(), expect, "{command}: {result:?}");
        }
        bridge.logout(visitor.uuid);
        bridge.logout(owner.uuid);
    })
    .unwrap();
}

#[test]
#[ignore = "requires the FTB context profile with networking enabled"]
fn network_guard() {
    use horizon_java_bridge::{Actor, network};
    assert!(!network::enabled());
    Bridge::run(|bridge| {
        let bridge = bridge.unwrap();
        assert!(network::enabled());
        std::thread::spawn(|| {
            assert!(network::negotiate(&[]).is_err());
            assert!(network::negotiate(&[0; 32768]).is_err());
            // Empty map is insufficient for the 43 required FTB channels.
            assert!(network::negotiate(&[0]).is_err());
            assert!(network::negotiate(&[0, 0]).is_err());
        })
        .join()
        .unwrap();
        let actor = Actor {
            uuid: 0xe07dc330_cb9f_34d0_b06c_7bb7282b33c4,
            name: "Owner",
            dimension: "minecraft:overworld",
            mode: 0,
            position: [15.5, -60., 4.5],
        };
        bridge.login(actor);
        assert!(bridge.take_payloads(1).is_none());
        let batch = bridge.take_payloads(actor.uuid).unwrap();
        let mut bytes = batch.as_slice();
        let mut count = 0;
        let mut configs = 0;
        let snapshot = network::registry_sync().unwrap();
        let registry = snapshot.is_some();
        let chisel = snapshot.as_ref().is_some_and(|s| s.starts_with(&[255; 4]));
        if chisel {
            assert!(!bridge.canceled_by(
                "chisel:futura_matrix",
                35723,
                [4, -60, 7],
                false,
                Some(actor)
            ));
        }
        while !bytes.is_empty() {
            let len = u32::from_be_bytes(bytes[..4].try_into().unwrap()) as usize;
            let payload = &bytes[4..4 + len];
            if payload[1..].starts_with(b"neoforge:config_file") {
                assert_eq!(count, configs);
                configs += 1;
            } else {
                assert!(
                    payload[1..].starts_with(b"ftb")
                        || (registry && payload[1..].starts_with(b"auroral:"))
                );
            }
            count += 1;
            bytes = &bytes[4 + len..];
        }
        assert!(count >= 3);
        assert_eq!(configs, if registry && !chisel { 2 } else { 1 });
        assert!(bridge.take_payloads(actor.uuid).is_none());
        bridge.inbound(actor.uuid, "ftbteams:open_gui", &[]);
        let gui = bridge.take_payloads(actor.uuid).unwrap();
        let name = b"ftbteams:open_my_team_gui";
        assert!(gui.windows(name.len()).any(|key| key == name));
        let visitor = Actor {
            name: "Visitor",
            uuid: 0xfa7b85cc_1229_3450_911b_6c762bf79a36,
            ..actor
        };
        bridge.login(visitor);
        let denied =
            || bridge.canceled_by("minecraft:stone", 1, [15, -60, 7], false, Some(visitor));
        let change = "ftbchunks:request_chunk_change_packet";
        let mut packet = [0u8; 12];
        packet[1] = 1;
        assert!(!denied());
        bridge.inbound(actor.uuid, change, &packet);
        assert!(denied());
        packet[0] = 1;
        packet[10] = 1;
        bridge.inbound(visitor.uuid, change, &packet);
        assert!(denied());
        packet[10] = 0;
        bridge.inbound(visitor.uuid, change, &packet);
        assert!(denied());
        bridge.inbound(actor.uuid, change, &packet);
        assert!(!denied());
        bridge.logout(visitor.uuid);
        bridge.logout(actor.uuid);
        bridge.login(actor);
        bridge.logout(actor.uuid);
        assert!(bridge.take_payloads(actor.uuid).is_none());
    })
    .unwrap();
    assert!(!network::enabled());
}

#[test]
#[ignore = "requires the isolated server pack and test-only listener"]
fn pack_registries() {
    assert_eq!(std::env::var("HORIZON_PACK_TEST").unwrap(), "inventory");
    Bridge::run(|bridge| assert!(bridge.is_some())).unwrap();
    for file in ["registry.tsv", "mods.tsv"] {
        assert!(std::fs::metadata(file).unwrap().len() > 0);
    }
}
