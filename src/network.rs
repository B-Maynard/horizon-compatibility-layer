//! Configuration may run on a connection thread. Only the stateless NeoForge
//! registration codec runs there. Player traffic stays on the simulation thread.
use super::{Bridge, JValue, LISTENER, thread};
use jni::objects::{JByteArray, JObject};
use std::sync::{Arc, RwLock};

static NETWORK: RwLock<Option<Arc<Bridge>>> = RwLock::new(None);

pub(super) struct Session;

impl Session {
    pub(super) fn open(bridge: &Arc<Bridge>) -> Option<Self> {
        if !bridge.network {
            return None;
        }
        *NETWORK.write().unwrap() = Some(Arc::clone(bridge));
        Some(Self)
    }
}

impl Drop for Session {
    fn drop(&mut self) {
        // Wait for concurrent registration callbacks before tearing down FML.
        NETWORK.write().unwrap().take();
    }
}

pub fn enabled() -> bool {
    NETWORK.read().unwrap().is_some()
}

pub fn negotiate(data: &[u8]) -> Result<Vec<u8>, String> {
    if data.is_empty() || data.len() > 32767 {
        return Err("invalid NeoForge query size".into());
    }
    NETWORK
        .read()
        .unwrap()
        .as_ref()
        .ok_or("NeoForge is unavailable")?
        .exchange(0, Some("neoforge:register"), data)?
        .filter(|reply| !reply.is_empty())
        .ok_or_else(|| "NeoForge negotiation failed".into())
}

/// Immutable snapshot built once after FML registration on the game thread.
pub fn registry_sync() -> Result<Option<Vec<u8>>, String> {
    NETWORK
        .read()
        .unwrap()
        .as_ref()
        .ok_or("NeoForge is unavailable")?
        .exchange(0, Some("horizon:registry_sync"), &[])
}

impl Bridge {
    fn exchange(
        &self,
        id: u128,
        channel: Option<&str>,
        data: &[u8],
    ) -> Result<Option<Vec<u8>>, String> {
        self.call(|env| {
            let key = match channel {
                Some(key) => env.new_string(key)?.into(),
                None => JObject::null(),
            };
            let body = match channel {
                Some(_) => env.byte_array_from_slice(data)?.into(),
                None => JObject::null(),
            };
            let result = env
                .call_static_method(
                    LISTENER,
                    "exchange",
                    "(JJLjava/lang/String;[B)[B",
                    &[
                        JValue::Long((id >> 64) as i64),
                        JValue::Long(id as i64),
                        JValue::Object(&key),
                        JValue::Object(&body),
                    ],
                )?
                .l()?;
            if result.is_null() {
                Ok(None)
            } else {
                env.convert_byte_array(JByteArray::from(result)).map(Some)
            }
        })
        .map_err(|e| format!("NeoForge exchange failed: {e}"))
    }

    pub fn inbound(&self, id: u128, channel: &str, data: &[u8]) {
        if !self.network
            || thread::current().id() != self.owner
            || data.len() > 32767
            || !matches!(
                channel.split_once(':'),
                Some(("ftbchunks" | "ftbteams" | "ftblibrary", _))
            )
        {
            return;
        }
        if let Err(e) = self.exchange(id, Some(channel), data) {
            eprintln!("[java-bridge] {channel}: {e}");
        }
    }

    /// Big-endian length followed by the gameplay codec's channel and data.
    pub fn take_payloads(&self, id: u128) -> Option<Vec<u8>> {
        if !self.network || thread::current().id() != self.owner {
            return None;
        }
        self.exchange(id, None, &[]).unwrap_or_else(|e| {
            eprintln!("[java-bridge] {e}");
            None
        })
    }
}
