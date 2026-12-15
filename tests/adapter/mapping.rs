//! Link directly to the protocol crate used in the patched engine build.
//! Each case needs a fresh process because dedicated registries are immutable.
use horizon_protocol::adapter::{ServerVersion, bind_neo_content};

fn main() {
    let version = ServerVersion::V26_1;
    let vanilla = version.ids().unwrap();
    assert!(!bind_neo_content(1505, None));
    assert!(!bind_neo_content(1522, Some((1167, 40924, 80000))));
    assert!(!bind_neo_content(1522, Some((1168, 29872, 80000))));
    assert!(!bind_neo_content(1522, Some((1168, 40924, 40924))));
    let (item, block) = match std::env::args().nth(1).as_deref() {
        Some("auroral") => (1522, None),
        // IDs from the pinned full pack census. Only this one block is bound.
        Some("matrix") => (30150, Some((22654, 783193, 802806))),
        _ => panic!("supply auroral or matrix"),
    };
    assert!(bind_neo_content(item, block));
    assert!(bind_neo_content(item, block));
    assert!(!bind_neo_content(item + 1, block));
    let ids = version.ids().unwrap();
    assert_eq!(ids.item.up(item), Some(1658));
    assert_eq!(ids.item.down(1658), Some(item));
    assert_eq!(ids.item.up(item + 1), None);
    for n in 0..1658 {
        assert_eq!(ids.item.down(n), vanilla.item.down(n));
    }
    for n in 0..35723 {
        assert_eq!(ids.block_state.down(n), vanilla.block_state.down(n));
    }
    if let Some((block, state, _)) = block {
        assert_eq!(ids.block.up(block), Some(1286));
        assert_eq!(ids.block.down(1286), Some(block));
        assert_eq!(ids.block_state.up(state), Some(35723));
        assert_eq!(ids.block_state.down(35723), Some(state));
        assert_eq!(ids.state_bits(), (20, 16));
        assert_eq!(ids.block_state.up(state + 1), None);
        assert!(!bind_neo_content(item, None));
    } else {
        assert_eq!(ids.block_state.down(35723), None);
        assert_eq!(ids.state_bits(), (15, 16));
        assert!(!bind_neo_content(item, Some((22654, 783193, 802806))));
    }
}
