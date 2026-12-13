//! Opaque short-lived command results. No command or module parsing happens here.
use std::{
    collections::HashMap,
    sync::Mutex,
    time::{Duration, Instant},
};
use tokio::sync::watch;

const TTL: Duration = Duration::from_secs(600);
const MAX_TASKS: usize = 512;

struct Task {
    device_key: String,
    created: Instant,
    result: watch::Sender<Option<String>>,
}

pub struct Tasks(Mutex<HashMap<String, Task>>);

impl Tasks {
    pub fn new() -> Self {
        Self(Mutex::new(HashMap::new()))
    }

    fn lock(&self) -> std::sync::MutexGuard<'_, HashMap<String, Task>> {
        let mut entries = self.0.lock().expect("task store poisoned");
        entries.retain(|_, task| task.created.elapsed() < TTL);
        entries
    }

    pub fn start(
        &self,
        id: &str,
        device_key: &str,
    ) -> Result<watch::Receiver<Option<String>>, &'static str> {
        let mut entries = self.lock();
        if entries.contains_key(id) {
            return Err("duplicate request");
        }
        if entries.len() >= MAX_TASKS {
            return Err("too many pending requests");
        }
        let (tx, rx) = watch::channel(None);
        entries.insert(
            id.to_owned(),
            Task {
                device_key: device_key.to_owned(),
                created: Instant::now(),
                result: tx,
            },
        );
        Ok(rx)
    }

    pub fn subscribe(&self, id: &str, device_key: &str) -> Option<watch::Receiver<Option<String>>> {
        self.lock()
            .get(id)
            .filter(|t| t.device_key == device_key)
            .map(|t| t.result.subscribe())
    }

    pub fn finish(&self, id: &str, device_key: &str, result: String) -> bool {
        let entries = self.lock();
        let Some(task) = entries.get(id).filter(|t| t.device_key == device_key) else {
            return false;
        };
        if task.result.borrow().is_none() {
            task.result.send_replace(Some(result));
        }
        true
    }

    pub fn remove(&self, id: &str) {
        self.lock().remove(id);
    }
}
