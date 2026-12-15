//! Optional, pre-boot bindings for Horizon's own block entity storage.
//! Only allow existing content blocks. Game code validates the combined registry.
use std::collections::{BTreeMap, BTreeSet};

pub fn configured<'a>(
    blocks: impl Iterator<Item = &'a str>,
) -> Result<BTreeMap<String, Vec<String>>, String> {
    let Some(spec) = std::env::var_os("HORIZON_JAVA_BLOCK_ENTITIES") else {
        return Ok(BTreeMap::new());
    };
    let text = spec
        .to_str()
        .ok_or("invalid block entity binding encoding")?;
    bindings(text, blocks.collect())
}

fn namespace(id: &str) -> Result<&str, String> {
    if let Some((ns, name)) = id.split_once(':')
        && ns != "minecraft"
        && !ns.is_empty()
        && !name.is_empty()
        && ns.bytes().chain(name.bytes()).all(|b| {
            b.is_ascii_lowercase() || b.is_ascii_digit() || matches!(b, b'_' | b'-' | b'.')
        })
    {
        return Ok(ns);
    }
    Err(format!("invalid Java block entity registration {id:?}"))
}

fn bindings(
    text: &str,
    mut available: BTreeSet<&str>,
) -> Result<BTreeMap<String, Vec<String>>, String> {
    let mut types = BTreeMap::<String, Vec<String>>::new();
    for pair in text.split(',') {
        let (block, kind) = pair.split_once('=').ok_or("expected block=type")?;
        if namespace(block)? != namespace(kind)? || !available.remove(block) {
            return Err(format!(
                "invalid, missing or duplicate content block {block} for {kind}"
            ));
        }
        types
            .entry(kind.to_owned())
            .or_default()
            .push(block.to_owned());
    }
    Ok(types)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn preserves_shared_type() {
        let map = bindings("a:b=a:d,a:c=a:d", BTreeSet::from(["a:b", "a:c"])).unwrap();
        assert_eq!(map["a:d"], ["a:b", "a:c"]);
    }

    #[test]
    fn refuses_ambiguous_or_unknown_ownership() {
        for text in [
            "",
            "a:b=",
            "a:b=a:c,a:b=a:d",
            "a:b=b:c",
            "a:c=a:b",
            "a:b=a:bad/id",
            "minecraft:stone=minecraft:stone",
        ] {
            assert!(
                bindings(text, BTreeSet::from(["a:b", "minecraft:stone"])).is_err(),
                "{text}"
            );
        }
    }
}
