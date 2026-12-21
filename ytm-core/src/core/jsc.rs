//! Solves the challenges on signed-in stream URLs (the `sig` signature and the `n`
//! throttling parameter) with yt-dlp's EJS solver, run in an embedded QuickJS, so no
//! Node or yt-dlp process is involved.
//!
//! Ported from upstream `ytm-rs` v0.5.0 `src/jsc.rs` with Android-safe worker thread
//! stack sizing and updated `include_str!` paths pointing to `ytm-core/assets/ejs/`.

use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use crossbeam_channel::{RecvTimeoutError, Sender};
use rquickjs::{Context, Runtime, qjs};
use tokio::sync::oneshot;

/// yt-dlp/ejs 0.8.0 (Unlicense; bundles meriyah, ISC, and astring, MIT), with the core
/// rebuilt with ejs's 40b7a7d (#81) until a release has it.
const LIB: &str = include_str!("../../assets/ejs/yt.solver.lib.min.js");
const CORE: &str = include_str!("../../assets/ejs/yt.solver.core.min.js");
/// A song's resolve and the next one's prefetch solve within seconds of each other.
const IDLE: Duration = Duration::from_secs(20);
/// YouTube rolls out new player versions every few days.
const PLAYER_TTL: Duration = Duration::from_secs(3600);
/// Far longer than preparing a player or a solve takes, even on a slow device.
const JS_LIMIT: Duration = Duration::from_secs(60);

/// Android bionic default thread stack is small; allocate an explicit 8 MiB stack
/// for the QuickJS worker thread and cap QuickJS recursion below it to avoid SIGSEGV.
const fn worker_stack_bytes() -> usize {
    if cfg!(target_os = "android") {
        8 << 20
    } else {
        16 << 20
    }
}

const fn max_js_stack_bytes() -> usize {
    if cfg!(target_os = "android") {
        6 << 20
    } else {
        64 << 20
    }
}

#[derive(Clone, Debug)]
pub struct Player {
    pub id: String,
    pub sts: u32,
}

type Reply<T> = oneshot::Sender<anyhow::Result<T>>;

enum Job {
    Preprocess {
        base: String,
        reply: Reply<String>,
    },
    Solve {
        path: PathBuf,
        n: Option<String>,
        sig: Option<String>,
        reply: Reply<(Option<String>, Option<String>)>,
    },
}

pub struct Solver {
    dir: PathBuf,
    worker: Mutex<Option<Sender<Job>>>,
    player: tokio::sync::Mutex<Option<(Player, Instant)>>,
    failed: Mutex<Option<Instant>>,
}

impl Solver {
    pub fn new(data_dir: &Path) -> Self {
        Self {
            dir: data_dir.join("ejs"),
            worker: Mutex::new(None),
            player: tokio::sync::Mutex::new(None),
            failed: Mutex::new(None),
        }
    }

    /// The current player version, preprocessed and ready to solve with.
    pub async fn player(&self, http: &reqwest::Client) -> anyhow::Result<Player> {
        let mut cached = self.player.lock().await;
        if let Some((p, _)) = cached.as_ref().filter(|(_, at)| at.elapsed() < PLAYER_TTL) {
            return Ok(p.clone());
        }
        if self
            .failed
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .is_some_and(|at| at.elapsed() < Duration::from_secs(600))
        {
            anyhow::bail!("the player couldn't be prepared a moment ago");
        }
        let res = self.prepare(http).await;
        match &res {
            Ok(p) => *cached = Some((p.clone(), Instant::now())),
            Err(_) => *self.failed.lock().unwrap_or_else(|e| e.into_inner()) = Some(Instant::now()),
        }
        res
    }

    async fn prepare(&self, http: &reqwest::Client) -> anyhow::Result<Player> {
        let iframe = http
            .get("https://www.youtube.com/iframe_api")
            .send()
            .await?
            .error_for_status()?
            .text()
            .await?;
        let id =
            player_id(&iframe).ok_or_else(|| anyhow::anyhow!("no player version in iframe_api"))?;
        let script = self.dir.join(format!("{id}.js"));
        let sts = match std::fs::read_to_string(self.dir.join(format!("{id}.sts")))
            .ok()
            .and_then(|s| s.trim().parse().ok())
        {
            Some(sts) if script.exists() => sts,
            _ => {
                let t = Instant::now();
                let url = format!(
                    "https://www.youtube.com/s/player/{id}/player_ias.vflset/en_US/base.js"
                );
                let base = http
                    .get(url)
                    .send()
                    .await?
                    .error_for_status()?
                    .text()
                    .await?;
                let sts = signature_timestamp(&base)
                    .ok_or_else(|| anyhow::anyhow!("no signatureTimestamp in player {id}"))?;
                let (reply, rx) = oneshot::channel();
                self.send(Job::Preprocess { base, reply })?;
                let pre = rx
                    .await?
                    .map_err(|e| e.context(format!("preparing player {id}")))?;
                if let Ok(old) = std::fs::read_dir(&self.dir) {
                    for f in old.flatten() {
                        let _ = std::fs::remove_file(f.path());
                    }
                }
                std::fs::create_dir_all(&self.dir)?;
                std::fs::write(&script, pre)?;
                std::fs::write(self.dir.join(format!("{id}.sts")), sts.to_string())?;
                log::info!("player {id} preprocessed in {:?}", t.elapsed());
                sts
            }
        };
        Ok(Player { id, sts })
    }

    pub fn ready(&self) -> bool {
        self.player.try_lock().is_ok_and(|p| p.is_some())
    }

    /// Prepare the current player and load it into the worker ahead of the first song.
    /// Returns `(player_id, sts)` for Kotlin status events.
    pub async fn warm(&self, http: &reqwest::Client) -> anyhow::Result<(String, u32)> {
        let player = self.player(http).await?;
        self.solve(&player, None, None).await?;
        Ok((player.id, player.sts))
    }

    pub async fn solve(
        &self,
        player: &Player,
        n: Option<String>,
        sig: Option<String>,
    ) -> anyhow::Result<(Option<String>, Option<String>)> {
        let path = self.dir.join(format!("{}.js", player.id));
        let (reply, rx) = oneshot::channel();
        self.send(Job::Solve {
            path: path.clone(),
            n: n.clone(),
            sig: sig.clone(),
            reply,
        })?;
        let res = match rx.await {
            Ok(res) => res,
            Err(_) => {
                let (reply, rx) = oneshot::channel();
                self.send(Job::Solve {
                    path,
                    n,
                    sig,
                    reply,
                })?;
                rx.await?
            }
        };
        res.map_err(|e| e.context(format!("player {}", player.id)))
    }

    fn send(&self, mut job: Job) -> anyhow::Result<()> {
        let mut worker = self.worker.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(tx) = worker.as_ref() {
            match tx.send(job) {
                Ok(()) => return Ok(()),
                Err(e) => job = e.0,
            }
        }
        let (tx, rx) = crossbeam_channel::unbounded();
        std::thread::Builder::new()
            .name("jsc".into())
            .stack_size(worker_stack_bytes())
            .spawn(move || {
                let mut loaded: Option<(PathBuf, Runtime, Context)> = None;
                loop {
                    match rx.recv_timeout(IDLE) {
                        Ok(Job::Preprocess { base, reply }) => {
                            let _ = reply.send(preprocess(&base));
                        }
                        Ok(Job::Solve {
                            path,
                            n,
                            sig,
                            reply,
                        }) => {
                            if loaded.as_ref().is_none_or(|(p, ..)| *p != path) {
                                loaded = None;
                                match load(&path) {
                                    Ok((rt, ctx)) => loaded = Some((path, rt, ctx)),
                                    Err(e) => {
                                        let _ = reply.send(Err(e));
                                        continue;
                                    }
                                }
                            }
                            let (_, rt, ctx) = loaded.as_ref().unwrap();
                            watchdog(rt);
                            let _ = reply.send(solve(ctx, n, sig));
                        }
                        Err(RecvTimeoutError::Timeout | RecvTimeoutError::Disconnected) => return,
                    }
                }
            })?;
        tx.send(job)
            .map_err(|_| anyhow::anyhow!("solver thread failed to start"))?;
        *worker = Some(tx);
        Ok(())
    }
}

fn js_err(ctx: &rquickjs::Ctx, e: rquickjs::Error) -> anyhow::Error {
    if matches!(e, rquickjs::Error::Exception) {
        let ex = ctx.catch();
        let msg = ex
            .as_exception()
            .map(|x| x.to_string())
            .or_else(|| ex.as_string().and_then(|s| s.to_string().ok()));
        anyhow::anyhow!("js: {}", msg.unwrap_or_else(|| "exception".into()))
    } else {
        anyhow::anyhow!("js: {e}")
    }
}

fn watchdog(rt: &Runtime) {
    let deadline = Instant::now() + JS_LIMIT;
    rt.set_interrupt_handler(Some(Box::new(move || Instant::now() >= deadline)));
}

fn preprocess(base: &str) -> anyhow::Result<String> {
    let rt = Runtime::new()?;
    rt.set_max_stack_size(max_js_stack_bytes());
    watchdog(&rt);
    let ctx = Context::full(&rt)?;
    ctx.with(|ctx| {
        let input = serde_json::json!({
            "type": "player",
            "player": base,
            "output_preprocessed": true,
            "requests": []
        });
        let src = format!(
            "{LIB}\nObject.assign(globalThis, lib);\n{CORE}\nJSON.stringify(jsc({input}))"
        );
        let out: String = ctx.eval(src).map_err(|e| js_err(&ctx, e))?;
        let v: serde_json::Value = serde_json::from_str(&out)?;
        v["preprocessed_player"]
            .as_str()
            .map(str::to_owned)
            .ok_or_else(|| anyhow::anyhow!("solver returned no player: {out:.200}"))
    })
}

fn load(path: &Path) -> anyhow::Result<(Runtime, Context)> {
    let t = Instant::now();
    let rt = Runtime::new()?;
    rt.set_max_stack_size(max_js_stack_bytes());
    watchdog(&rt);
    let ctx = Context::full(&rt)?;
    let cached = path.with_extension("qbc");
    let fresh = match std::fs::read(&cached) {
        Ok(bc) => ctx
            .with(|ctx| run_bytecode(&ctx, &bc))
            .inspect_err(|e| log::info!("jsc: cached bytecode unusable ({e:#}); recompiling"))
            .is_err(),
        Err(_) => true,
    };
    if fresh {
        let bc = compile(&std::fs::read_to_string(path)?)?;
        ctx.with(|ctx| run_bytecode(&ctx, &bc))?;
        let _ = std::fs::write(&cached, &bc);
    }
    log::debug!("jsc: loaded solver in {:?}", t.elapsed());
    Ok((rt, ctx))
}

fn compile(pre: &str) -> anyhow::Result<Vec<u8>> {
    let rt = Runtime::new()?;
    rt.set_max_stack_size(max_js_stack_bytes());
    watchdog(&rt);
    let ctx = Context::full(&rt)?;
    let src = format!(
        "var _r = {{n: null, sig: null}};\n(function (_result) {{\n{pre}\n}})(_r);\n\0"
    );
    ctx.with(|ctx| unsafe {
        let c = ctx.as_raw().as_ptr();
        let flags = (qjs::JS_EVAL_TYPE_GLOBAL | qjs::JS_EVAL_FLAG_COMPILE_ONLY) as i32;
        let f = qjs::JS_Eval(
            c,
            src.as_ptr().cast(),
            (src.len() - 1) as _,
            c"solver.js".as_ptr(),
            flags,
        );
        if qjs::JS_IsException(f) {
            return Err(js_err(&ctx, rquickjs::Error::Exception));
        }
        let mut len = 0;
        let flags = (qjs::JS_WRITE_OBJ_BYTECODE
            | qjs::JS_WRITE_OBJ_STRIP_SOURCE
            | qjs::JS_WRITE_OBJ_STRIP_DEBUG) as i32;
        let buf = qjs::JS_WriteObject(c, &mut len, f, flags);
        qjs::JS_FreeValue(c, f);
        anyhow::ensure!(!buf.is_null(), "js: couldn't write bytecode");
        let out = std::slice::from_raw_parts(buf, len as usize).to_vec();
        qjs::js_free(c, buf.cast());
        Ok(out)
    })
}

fn run_bytecode(ctx: &rquickjs::Ctx, bc: &[u8]) -> anyhow::Result<()> {
    unsafe {
        let c = ctx.as_raw().as_ptr();
        let f = qjs::JS_ReadObject(
            c,
            bc.as_ptr(),
            bc.len() as _,
            qjs::JS_READ_OBJ_BYTECODE as i32,
        );
        if qjs::JS_IsException(f) {
            return Err(js_err(ctx, rquickjs::Error::Exception));
        }
        let r = qjs::JS_EvalFunction(c, f);
        if qjs::JS_IsException(r) {
            return Err(js_err(ctx, rquickjs::Error::Exception));
        }
        qjs::JS_FreeValue(c, r);
    }
    Ok(())
}

fn solve(
    ctx: &Context,
    n: Option<String>,
    sig: Option<String>,
) -> anyhow::Result<(Option<String>, Option<String>)> {
    ctx.with(|ctx| {
        let run = |kind: &str, input: Option<String>| -> anyhow::Result<Option<String>> {
            let Some(input) = input else { return Ok(None) };
            let src = format!("_r.{kind}({})", serde_json::to_string(&input)?);
            let out: String = ctx.eval(src).map_err(|e| js_err(&ctx, e))?;
            Ok(Some(out))
        };
        Ok((run("n", n)?, run("sig", sig)?))
    })
}

fn player_id(iframe: &str) -> Option<String> {
    iframe.match_indices("player").find_map(|(i, _)| {
        let rest = iframe[i + 6..].trim_start_matches(['\\', '/']);
        let id = rest.get(..8)?;
        (id.bytes().all(|b| b.is_ascii_hexdigit()) && rest[8..].starts_with(['\\', '/']))
            .then(|| id.to_owned())
    })
}

fn signature_timestamp(base: &str) -> Option<u32> {
    ["signatureTimestamp", "sts"].iter().find_map(|key| {
        base.match_indices(key).find_map(|(i, _)| {
            let rest = base[i + key.len()..]
                .trim_start()
                .strip_prefix(':')?
                .trim_start();
            let digits: String = rest.chars().take_while(char::is_ascii_digit).collect();
            (digits.len() == 5).then(|| digits.parse().ok()).flatten()
        })
    })
}
