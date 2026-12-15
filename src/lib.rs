//! Synchronous, dedicated-server-only proof of concept. Java receives a block key, state ID and position.
mod bindings;
pub mod block_entities;
pub mod network;
mod players;
use jni::{
    InitArgsBuilder, JNIEnv, JNIVersion, JavaVM, errors::Result as JniResult, objects::JValue,
};
use std::{
    env,
    path::Path,
    sync::Arc,
    sync::atomic::{AtomicBool, Ordering},
    thread::{self, ThreadId},
    time::Instant,
};

const LISTENER: &str = "bridge/Bindings";
static STARTED: AtomicBool = AtomicBool::new(false);

/// Borrowed only for one synchronous call. No live game references cross JNI.
#[derive(Clone, Copy, Debug)]
pub struct Actor<'a> {
    pub uuid: u128,
    pub name: &'a str,
    pub dimension: &'a str,
    pub mode: i32,
    pub position: [f64; 3],
}

pub struct Bridge {
    vm: JavaVM,
    owner: ThreadId,
    trace: bool,
    network: bool,
}

impl Bridge {
    /// An unset flag is the entire disabled path. Never search for Java here.
    pub fn run<T>(server: impl FnOnce(Option<Arc<Self>>) -> T) -> Result<T, String> {
        let Some(path) = env::var_os("HORIZON_JAVA_LISTENER") else {
            return Ok(server(None));
        };
        let bridge = Self::start(
            Path::new(&path),
            env::var_os("HORIZON_JAVA_TRACE").as_deref() == Some("1".as_ref()),
        )
        .map(Arc::new)
        .map_err(|e| format!("Horizon Java bridge startup failed: {e}"))?;
        // One outer guard keeps Java thread identity stable for the entire tick loop.
        // Nested guards in call() reuse the attachment. Detach before dropping the VM.
        let _thread = bridge
            .vm
            .attach_current_thread()
            .map_err(|e| format!("cannot attach simulation thread: {e}"))?;
        bridge.probe().map_err(|e| {
            format!(
                "listener startup failed at {}: {e}",
                Path::new(&path).display()
            )
        })?;
        let session = network::Session::open(&bridge);
        let result = server(Some(Arc::clone(&bridge)));
        drop(session);
        bridge
            .call(|env| {
                env.call_static_method(LISTENER, "shutdown", "()V", &[])?
                    .v()
            })
            .map_err(|e| format!("listener shutdown failed: {e}"))?;
        Ok(result)
    }

    fn start(jar: &Path, trace: bool) -> Result<Self, String> {
        if !jar.is_file() {
            return Err(format!("expected a listener JAR at {}", jar.display()));
        }
        let path = jar.canonicalize().map_err(|e| e.to_string())?;
        let mut paths = vec![path];
        let neo = env::var_os("HORIZON_NEOFORGE_CLASSPATH");
        if let Some(cp) = &neo {
            paths.extend(env::split_paths(cp));
        }
        let classpath = env::join_paths(paths)
            .map_err(|e| e.to_string())?
            .into_string()
            .map_err(|_| "listener path must be UTF-8")?;
        let args = InitArgsBuilder::new()
            .version(JNIVersion::V8)
            .option("-Xrs") // Leave server shutdown signals to Horizon.
            .option(format!("-Djava.class.path={classpath}"));
        let args = if neo.is_some() {
            args.option("--add-opens=java.base/java.lang.invoke=ALL-UNNAMED")
                .option("--add-exports=jdk.naming.dns/com.sun.jndi.dns=java.naming")
                .option("-DlibraryDirectory=libraries")
                .option("-Djava.net.preferIPv6Addresses=system")
                .option("-Xmx1500m")
                .option("-XX:TieredStopAtLevel=1")
        } else {
            args
        };
        let args = args.build().map_err(|e| e.to_string())?;

        // HotSpot does not support restarting a destroyed VM in this process.
        if STARTED.swap(true, Ordering::AcqRel) {
            return Err("JVM startup already attempted in this process".into());
        }
        Ok(Self {
            vm: JavaVM::new(args)
                .map_err(|e| format!("cannot start HotSpot (check JAVA_HOME): {e}"))?,
            owner: thread::current().id(),
            trace,
            network: env::var_os("HORIZON_NEOFORGE_NETWORK").as_deref() == Some("1".as_ref()),
        })
    }

    fn probe(&self) -> Result<(), String> {
        let pong = self
            .call(|env| {
                bindings::verify(env)?;
                players::verify(env)?;
                env.get_static_method_id(LISTENER, "shutdown", "()V")?;
                env.call_static_method(LISTENER, "ping", "()I", &[])?.i()
            })
            .map_err(|e| format!("cannot initialize {LISTENER}: {e}"))?;
        if pong != 42 {
            return Err(format!("listener returned {pong}, expected 42"));
        }
        eprintln!("[java-bridge] ready ping={pong} thread={:?}", self.owner);
        Ok(())
    }

    fn call<T>(&self, f: impl FnOnce(&mut JNIEnv<'_>) -> JniResult<T>) -> JniResult<T> {
        let mut env = self.vm.attach_current_thread()?;
        let result = env.with_local_frame(8, f);
        if env.exception_check()? {
            env.exception_describe()?;
            env.exception_clear()?;
            return Err(jni::errors::Error::JavaException);
        }
        result
    }

    /// Preserve native vetoes, and fail closed on dispatch errors.
    pub fn canceled(&self, block: &str, state: u32, pos: [i32; 3], already_canceled: bool) -> bool {
        self.canceled_by(block, state, pos, already_canceled, None)
    }

    pub fn canceled_by(
        &self,
        block: &str,
        state: u32,
        pos: [i32; 3],
        already_canceled: bool,
        actor: Option<Actor<'_>>,
    ) -> bool {
        if already_canceled {
            return true;
        }
        if thread::current().id() != self.owner {
            eprintln!("[java-bridge] refusing off-thread break of {block}");
            return true;
        }
        let start = self.trace.then(Instant::now);
        let veto = self
            .call(|env| bindings::break_block(env, block, state as i32, pos, actor))
            .unwrap_or_else(|e| {
                eprintln!("[java-bridge] canceling break of {block}: {e}");
                true
            });
        if let Some(start) = start {
            eprintln!(
                "[java-bridge] block={block} canceled={veto} elapsed_ns={}",
                start.elapsed().as_nanos()
            );
        }
        veto
    }

    /// Notification only. A failed observer cannot roll back an already removed block.
    pub fn destroyed(&self, block: &str, state: u32, pos: [i32; 3]) {
        if thread::current().id() != self.owner {
            eprintln!("[java-bridge] refusing off-thread removal notification for {block}");
            return;
        }
        if let Err(e) =
            self.call(|env| bindings::player_destroyed_block(env, block, state as i32, pos))
        {
            eprintln!("[java-bridge] removal listener failed for {block}: {e}");
        } else if self.trace {
            eprintln!("[java-bridge] removed={block} state={state} pos={pos:?}");
        }
    }
}

impl Drop for Bridge {
    fn drop(&mut self) {
        // SAFETY: the VM is private. All JNI calls borrow self synchronously,
        // and every AttachGuard and local reference has left scope before Drop.
        // No Java code gets a Rust pointer or registers native callbacks.
        match unsafe { self.vm.destroy() } {
            Ok(()) => eprintln!("[java-bridge] stopped"),
            Err(e) => eprintln!("[java-bridge] JVM shutdown failed: {e}"),
        }
    }
}
