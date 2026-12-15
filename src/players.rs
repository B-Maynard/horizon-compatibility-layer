//! Player lifecycle and command forwarding on the simulation thread.
use super::{Actor, Bridge, JNIEnv, JValue, JniResult, LISTENER, thread};
use jni::objects::{JObject, JString};

const PLAYER: &str =
    "(JJLjava/lang/String;Ljava/lang/String;IDDDLjava/lang/String;)Ljava/lang/String;";

pub(super) fn verify(env: &mut JNIEnv<'_>) -> JniResult<()> {
    env.get_static_method_id(LISTENER, "player", PLAYER)?;
    env.get_static_method_id(LISTENER, "logout", "(JJ)V")?;
    Ok(())
}

impl Bridge {
    fn player(&self, actor: Actor<'_>, command: Option<&str>) -> JniResult<Option<String>> {
        self.call(|env| {
            let name = env.new_string(actor.name)?;
            let dimension = env.new_string(actor.dimension)?;
            let command = match command {
                Some(line) => env.new_string(line)?.into(),
                None => JObject::null(),
            };
            let [x, y, z] = actor.position;
            let result = env
                .call_static_method(
                    LISTENER,
                    "player",
                    PLAYER,
                    &[
                        JValue::Long((actor.uuid >> 64) as i64),
                        JValue::Long(actor.uuid as i64),
                        JValue::Object(&name),
                        JValue::Object(&dimension),
                        JValue::Int(actor.mode),
                        JValue::Double(x),
                        JValue::Double(y),
                        JValue::Double(z),
                        JValue::Object(&command),
                    ],
                )?
                .l()?;
            if result.is_null() {
                return Ok(None);
            }
            let reply = JString::from(result);
            Ok(Some(env.get_string(&reply)?.into()))
        })
    }

    pub fn login(&self, actor: Actor<'_>) {
        if thread::current().id() != self.owner {
            eprintln!("[java-bridge] refusing off-thread login");
            return;
        }
        if let Err(e) = self.player(actor, None) {
            eprintln!("[java-bridge] login failed for {}: {e}", actor.name);
        }
    }

    pub fn logout(&self, id: u128) {
        if thread::current().id() != self.owner {
            eprintln!("[java-bridge] refusing off-thread logout");
            return;
        }
        if let Err(e) = self.call(|env| {
            env.call_static_method(
                LISTENER,
                "logout",
                "(JJ)V",
                &[JValue::Long((id >> 64) as i64), JValue::Long(id as i64)],
            )?
            .v()
        }) {
            eprintln!("[java-bridge] logout failed for {id:032x}: {e}");
        }
    }

    /// None leaves the command to Horizon. A Java error consumes the command.
    pub fn player_command(&self, actor: Actor<'_>, line: &str) -> Option<String> {
        if thread::current().id() != self.owner {
            return None;
        }
        self.player(actor, Some(line)).unwrap_or_else(|e| {
            eprintln!("[java-bridge] command failed for {}: {e}", actor.name);
            Some(String::new())
        })
    }
}
