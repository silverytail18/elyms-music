// SPDX-License-Identifier: GPL-3.0-or-later

use std::collections::HashMap;
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::{Arc, LazyLock, Mutex, MutexGuard};

use jni::JNIEnv;
use jni::objects::{JByteArray, JObject};
use jni::sys::jlong;
use qqmusic_api::qmc::{Qmc2Map, Qmc2Rc4};
use zeroize::Zeroizing;

// 与 NativeBindings 的状态码配对。正数保留给会话，永不传出指针。
const OK: jlong = 0;
const INVALID_INPUT: jlong = -1;
const INVALID_SESSION: jlong = -2;
const PROCESSING_FAILED: jlong = -3;
type Outcome = Result<jlong, jlong>;

enum Cipher {
    Map(Qmc2Map),
    Rc4(Qmc2Rc4),
}

impl Cipher {
    fn new(material: &[u8]) -> Result<Self, jlong> {
        // 与锁定修订私有 Qmc2Cipher::new 的分派一致，只接收调用者提供的字节。
        if material.len() > 300 {
            Qmc2Rc4::new(material).map(Self::Rc4)
        } else {
            Qmc2Map::new(material).map(Self::Map)
        }
        .map_err(|_| INVALID_INPUT)
    }

    fn process(&self, input: &[u8], offset: usize) -> Zeroizing<Vec<u8>> {
        Zeroizing::new(match self {
            Self::Map(cipher) => cipher.decrypt(input, offset),
            Self::Rc4(cipher) => cipher.decrypt(input, offset),
        })
    }
}

// 表锁只管理编号和查找。取出 Option 后即使仍有排队者持有 Arc，也不再持有材料。
type Slot = Arc<Mutex<Option<Cipher>>>;

#[derive(Default)]
struct Registry {
    last: jlong,
    slots: HashMap<jlong, Slot>,
}

static SESSIONS: LazyLock<Mutex<Registry>> = LazyLock::new(Mutex::default);

fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(|poison| poison.into_inner())
}

fn lookup(id: jlong) -> Option<Slot> {
    lock(&SESSIONS).slots.get(&id).cloned()
}

fn destroy(id: jlong) {
    if let Some(slot) = lookup(id) {
        let mut session = lock(&slot);
        drop(session.take());
        lock(&SESSIONS).slots.remove(&id);
    }
}

fn boundary(env: &JNIEnv, operation: impl FnOnce() -> Outcome) -> jlong {
    let result = catch_unwind(AssertUnwindSafe(operation)).unwrap_or(Err(PROCESSING_FAILED));
    if result.is_err() {
        // JNI 出错时清除挂起异常，不能让原始异常越过契约边界。
        let _ = env.exception_clear();
    }
    result.unwrap_or_else(|status| status)
}

fn read(env: &JNIEnv, bytes: &JByteArray) -> Result<Zeroizing<Vec<u8>>, jlong> {
    let copy = Zeroizing::new(
        env.convert_byte_array(bytes)
            .map_err(|_| PROCESSING_FAILED)?,
    );
    if env.exception_check().map_err(|_| PROCESSING_FAILED)? {
        return Err(PROCESSING_FAILED);
    }
    Ok(copy)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeBindings_create(
    env: JNIEnv,
    _receiver: JObject,
    material: JByteArray,
) -> jlong {
    boundary(&env, || {
        if material.is_null() {
            return Err(INVALID_INPUT);
        }
        let cipher = Cipher::new(&read(&env, &material)?)?;
        let mut registry = lock(&SESSIONS);
        let id = registry.last.checked_add(1).ok_or(PROCESSING_FAILED)?;
        registry.last = id;
        registry
            .slots
            .insert(id, Arc::new(Mutex::new(Some(cipher))));
        Ok(id)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeBindings_process(
    env: JNIEnv,
    _receiver: JObject,
    id: jlong,
    offset: jlong,
    block: JByteArray,
) -> jlong {
    boundary(&env, || {
        let slot = lookup(id).ok_or(INVALID_SESSION)?;
        let session = lock(&slot);
        let cipher = session.as_ref().ok_or(INVALID_SESSION)?;
        if block.is_null() || offset < 0 {
            return Err(INVALID_INPUT);
        }
        let len = env
            .get_array_length(&block)
            .map_err(|_| PROCESSING_FAILED)?;
        let end = offset.checked_add(jlong::from(len)).ok_or(INVALID_INPUT)?;
        if len == 0 || usize::try_from(end).is_err() {
            return Err(INVALID_INPUT);
        }
        let input = read(&env, &block)?;
        let output = cipher.process(&input, offset as usize);
        if output.len() != input.len() {
            return Err(PROCESSING_FAILED);
        }
        // SAFETY: u8 与 JNI jbyte (i8) 大小、对齐相同，所有位型有效。只读借用到回写结束。
        let signed = unsafe { std::slice::from_raw_parts(output.as_ptr().cast(), output.len()) };
        env.set_byte_array_region(&block, 0, signed)
            .map_err(|_| PROCESSING_FAILED)?;
        Ok(OK)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeBindings_destroy(
    env: JNIEnv,
    _receiver: JObject,
    id: jlong,
) -> jlong {
    boundary(&env, || {
        destroy(id);
        Ok(OK)
    })
}

mod login;

#[cfg(all(test, not(target_os = "android")))]
mod tests;
