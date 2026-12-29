// SPDX-License-Identifier: GPL-3.0-or-later

use std::collections::{HashMap, VecDeque};
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::sync::{Arc, LazyLock, Mutex, MutexGuard};

use std::time::{Duration, SystemTime, UNIX_EPOCH};

use base64::{Engine, engine::general_purpose::STANDARD};
use jni::JNIEnv;
use jni::objects::{JObject, JString};
use jni::sys::{jlong, jstring};
use qqmusic_api::auth::{
    DesktopQrPoll, OAuthExchange, create_desktop_qr, exchange_oauth_code, mobile_qr_launch_url,
    oauth_callback_contract, oauth_callback_url_prefix, poll_desktop_qr,
};
use qqmusic_api::models::login::{QR, QRCodeLoginEvents, QRLoginResult};
use qqmusic_api::modules::login::{LoginApi, MobileLoginEvent};
use qqmusic_api::{
    CancellationToken, Client, Credential, NetworkErrorKind, OAuthLoginProvider, Platform, QmError,
    QrLoginReason,
};
use serde::{Deserialize, Serialize};
use zeroize::Zeroizing;

// 与 NativeLoginBindings 的状态码段严格配对（独立于解密面 0/-1/-2/-3）。
// 正数保留给 attempt 编号，永不传出指针。
pub(crate) const LOGIN_OK: jlong = 0;
pub(crate) const LOGIN_CHECK_EXPIRED: jlong = 1;
pub(crate) const STATUS_NETWORK: jlong = -10;
pub(crate) const STATUS_CREDENTIAL_EXPIRED: jlong = -11;
pub(crate) const STATUS_CREDENTIAL_REFRESH: jlong = -12;
pub(crate) const STATUS_LOGIN_BUSINESS: jlong = -13;
pub(crate) const STATUS_QR_FLOW: jlong = -14;
pub(crate) const STATUS_CANCELLED: jlong = -15;
pub(crate) const STATUS_PROTOCOL: jlong = -16;
pub(crate) const STATUS_UNAVAILABLE: jlong = -17;

const MAX_EVENT_QUEUE: usize = 128;

/// 结构化错误载荷（经 `loginLastError` 返回，取后即清）。
/// 不携带原始响应体、cookie 或令牌，仅暴露脱敏后的类别与错误码。
#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
pub(crate) struct LoginErrorPayload {
    pub(crate) category: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub(crate) code: Option<i64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub(crate) reason: Option<String>,
    pub(crate) retryable: bool,
    pub(crate) message: String,
}

impl LoginErrorPayload {
    fn new(
        category: &str,
        code: Option<i64>,
        reason: Option<&str>,
        retryable: bool,
        message: impl Into<String>,
    ) -> Self {
        Self {
            category: category.to_owned(),
            code,
            reason: reason.map(str::to_owned),
            retryable,
            message: message.into(),
        }
    }

    fn protocol(message: impl Into<String>) -> Self {
        Self::new("protocol", Some(STATUS_PROTOCOL), None, false, message)
    }

    fn unavailable(message: impl Into<String>) -> Self {
        Self::new("unavailable", Some(STATUS_UNAVAILABLE), None, false, message)
    }

    fn to_json(&self) -> String {
        serde_json::to_string(self).unwrap_or_else(|_| {
            r#"{"category":"protocol","code":-16,"retryable":false,"message":"error serialization failed"}"#.to_owned()
        })
    }
}

/// 移动扫码事件 DTO；`credential` 直接复用库 `Credential` 的 serde wire 形态。
#[derive(Debug, Clone, Serialize, Deserialize)]
pub(crate) struct LoginEvent {
    #[serde(rename = "type")]
    pub(crate) kind: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub(crate) code: Option<i64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub(crate) credential: Option<Credential>,
}

impl LoginEvent {
    pub(crate) fn from_mobile_event(
        event: MobileLoginEvent,
        credential: Option<Credential>,
    ) -> Self {
        use MobileLoginEvent::*;
        let kind = match event {
            Connected => "connected",
            Subscribed => "subscribed",
            Scanned => "scanned",
            CredentialsParsed | Exchanging => "exchanging",
            Exchanged => "exchanged",
            Refused => "refused",
            Expired => "expired",
            Failure { .. } => "failed",
        };
        Self {
            kind: kind.to_owned(),
            code: if let Failure { code } = event { code } else { None },
            credential: credential.filter(|_| event == Exchanged),
        }
    }
}

#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
struct OAuthCallbackContractJson {
    host: &'static str,
    path: &'static str,
    login_type: &'static str,
    surl: &'static str,
    url_prefix: &'static str,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ExchangeJson {
    credential: Credential,
    cookie_header: String,
    expires_at_ms: u64,
}

/// 单个登录 attempt 的隔离状态。
/// - `client` 按 attempt 新建，不共享全局会话状态；
/// - `qrsig` 仅存 Rust 槽内，随槽销毁时由 `Zeroizing` 清零，永不暴露给 Kotlin；
/// - 桥内不持久化任何会话。
pub(crate) struct AttemptState {
    pub(crate) generation: u64,
    pub(crate) client: Client,
    mobile_qr: Option<QR>,
    mobile_failure_code: Option<i64>,
    pub(crate) cancellation: CancellationToken,
    pub(crate) task_abort: Option<tokio::task::AbortHandle>,
    pub(crate) qrsig: Option<Zeroizing<String>>,
    pub(crate) events: VecDeque<LoginEvent>,
    pub(crate) last_error: Option<LoginErrorPayload>,
}

impl AttemptState {
    fn push_event(&mut self, event: LoginEvent) {
        if self.events.len() >= MAX_EVENT_QUEUE {
            self.events.pop_front();
        }
        self.events.push_back(event);
    }
}

type AttemptSlot = Arc<Mutex<Option<AttemptState>>>;

#[derive(Default)]
struct AttemptRegistry {
    last_id: jlong,
    generation: u64,
    slots: HashMap<jlong, AttemptSlot>,
}

// 登录域独立静态注册表，与解密面 SESSIONS 零共享。
static ATTEMPTS: LazyLock<Mutex<AttemptRegistry>> = LazyLock::new(Mutex::default);

// 非 attempt 级调用（如纯构造/刷新/探活/登出，或 attempt 创建前失败）的全局错误槽。
static GLOBAL_LAST_ERROR: LazyLock<Mutex<Option<LoginErrorPayload>>> =
    LazyLock::new(|| Mutex::new(None));

// 登录专用多线程 tokio 运行时，懒初始化；解密热路径永不触及。
static LOGIN_RUNTIME: LazyLock<Result<tokio::runtime::Runtime, String>> = LazyLock::new(|| {
    tokio::runtime::Builder::new_multi_thread()
        .worker_threads(2)
        .thread_name("elyms-login")
        .enable_all()
        .build()
        .map_err(|err| format!("login runtime init failed: {err}"))
});

fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(|poison| poison.into_inner())
}

fn ensure_runtime() -> Result<&'static tokio::runtime::Runtime, LoginErrorPayload> {
    match LOGIN_RUNTIME.as_ref() {
        Ok(rt) => Ok(rt),
        Err(msg) => Err(LoginErrorPayload::unavailable(msg.clone())),
    }
}

pub(crate) fn lookup_attempt(id: jlong) -> Option<AttemptSlot> {
    if id <= 0 {
        return None;
    }
    lock(&ATTEMPTS).slots.get(&id).cloned()
}

fn set_global_error(payload: LoginErrorPayload) {
    *lock(&GLOBAL_LAST_ERROR) = Some(payload);
}

fn take_global_error() -> Option<LoginErrorPayload> {
    lock(&GLOBAL_LAST_ERROR).take()
}

pub(crate) fn take_error(attempt_id: jlong) -> Option<LoginErrorPayload> {
    if attempt_id == 0 {
        return take_global_error();
    }
    let slot = lookup_attempt(attempt_id)?;
    let mut guard = lock(&slot);
    guard.as_mut().and_then(|state| state.last_error.take())
}

#[cfg(test)]
pub(crate) fn push_attempt_event(attempt_id: jlong, event: LoginEvent) -> bool {
    let Some(slot) = lookup_attempt(attempt_id) else {
        return false;
    };
    let mut guard = lock(&slot);
    let Some(state) = guard.as_mut() else {
        return false;
    };
    state.push_event(event);
    true
}

#[cfg(test)]
pub(crate) fn store_attempt_qrsig(attempt_id: jlong, qrsig: Zeroizing<String>) -> bool {
    let Some(slot) = lookup_attempt(attempt_id) else {
        return false;
    };
    let mut guard = lock(&slot);
    let Some(state) = guard.as_mut() else {
        return false;
    };
    state.qrsig = Some(qrsig);
    true
}

#[allow(dead_code)]
pub(crate) fn map_qm_error(err: &QmError) -> (jlong, LoginErrorPayload) {
    match err {
        QmError::Network(net) if net.kind == NetworkErrorKind::Cancelled => (
            STATUS_CANCELLED,
            LoginErrorPayload::new(
                "cancelled",
                Some(STATUS_CANCELLED),
                None,
                false,
                "login attempt cancelled",
            ),
        ),
        QmError::Network(net) => (
            STATUS_NETWORK,
            LoginErrorPayload::new(
                "network",
                Some(STATUS_NETWORK),
                Some(network_kind_str(net.kind)),
                err.is_retryable(),
                net.message.clone(),
            ),
        ),
        QmError::CredentialExpired(msg) | QmError::CredentialInvalid(msg) => (
            STATUS_CREDENTIAL_EXPIRED,
            LoginErrorPayload::new(
                "credential_expired",
                Some(STATUS_CREDENTIAL_EXPIRED),
                None,
                false,
                msg.clone(),
            ),
        ),
        QmError::CredentialRefresh(msg) => (
            STATUS_CREDENTIAL_REFRESH,
            LoginErrorPayload::new(
                "credential_refresh",
                Some(STATUS_CREDENTIAL_REFRESH),
                None,
                false,
                msg.clone(),
            ),
        ),
        QmError::Login { message, code } => (
            STATUS_LOGIN_BUSINESS,
            LoginErrorPayload::new("login_business", Some(*code), None, false, message.clone()),
        ),
        QmError::QrLogin { reason } => (
            STATUS_QR_FLOW,
            LoginErrorPayload::new(
                "qr_flow",
                Some(STATUS_QR_FLOW),
                Some(qr_reason_str(*reason)),
                false,
                format!("qr login outcome: {}", qr_reason_str(*reason)),
            ),
        ),
        QmError::RateLimited => (
            STATUS_LOGIN_BUSINESS,
            LoginErrorPayload::new("login_business", Some(2001), None, true, "rate limited"),
        ),
        QmError::Http { status, .. } => {
            if *status == 429 || *status >= 500 {
                (
                    STATUS_NETWORK,
                    LoginErrorPayload::new(
                        "network",
                        Some(i64::from(*status)),
                        None,
                        true,
                        format!("http error: status {status}"),
                    ),
                )
            } else {
                (
                    STATUS_PROTOCOL,
                    LoginErrorPayload::new(
                        "protocol",
                        Some(i64::from(*status)),
                        None,
                        false,
                        format!("http error: status {status}"),
                    ),
                )
            }
        }
        QmError::GlobalApi { code, .. } => (
            STATUS_PROTOCOL,
            LoginErrorPayload::new(
                "protocol",
                Some(*code),
                None,
                true,
                format!("global api error (code {code})"),
            ),
        ),
        QmError::CgiApi { code, .. } => {
            if matches!(*code, 1000 | 104401 | 104400) {
                (
                    STATUS_CREDENTIAL_EXPIRED,
                    LoginErrorPayload::new(
                        "credential_expired",
                        Some(*code),
                        None,
                        false,
                        format!("credential expired (code {code})"),
                    ),
                )
            } else {
                (
                    STATUS_LOGIN_BUSINESS,
                    LoginErrorPayload::new(
                        "login_business",
                        Some(*code),
                        None,
                        err.is_retryable(),
                        format!("cgi api error (code {code})"),
                    ),
                )
            }
        }
        QmError::Protocol { stage, message } => (
            STATUS_PROTOCOL,
            LoginErrorPayload::new(
                "protocol",
                Some(STATUS_PROTOCOL),
                Some(stage),
                false,
                message.clone(),
            ),
        ),
        QmError::ApiData(msg)
        | QmError::Deserialize(msg)
        | QmError::JsonPath(msg)
        | QmError::ValueError(msg)
        | QmError::Other(msg) => (STATUS_PROTOCOL, LoginErrorPayload::protocol(msg.clone())),
        QmError::SignatureRequired => (
            STATUS_PROTOCOL,
            LoginErrorPayload::new(
                "protocol",
                Some(2000),
                None,
                false,
                "signature required (code 2000)",
            ),
        ),
        QmError::Io(msg) => (
            STATUS_NETWORK,
            LoginErrorPayload::new("network", Some(STATUS_NETWORK), None, false, msg.clone()),
        ),
    }
}

#[allow(dead_code)]
fn network_kind_str(kind: NetworkErrorKind) -> &'static str {
    match kind {
        NetworkErrorKind::Timeout => "timeout",
        NetworkErrorKind::Connect => "connect",
        NetworkErrorKind::Builder => "builder",
        NetworkErrorKind::Redirect => "redirect",
        NetworkErrorKind::Body => "body",
        NetworkErrorKind::Cancelled => "cancelled",
        NetworkErrorKind::Other => "other",
    }
}

#[allow(dead_code)]
fn qr_reason_str(reason: QrLoginReason) -> &'static str {
    match reason {
        QrLoginReason::Refused => "refused",
        QrLoginReason::Timeout => "timeout",
        QrLoginReason::MissingCredential => "missing_credential",
        QrLoginReason::LoginFailed => "login_failed",
        QrLoginReason::FlowEnded => "flow_ended",
    }
}

fn attempt_create_impl() -> Result<jlong, jlong> {
    if let Err(err) = ensure_runtime() {
        set_global_error(err);
        return Err(STATUS_UNAVAILABLE);
    }
    let client = Client::new(None, Some(Platform::Android)).map_err(|err| {
        set_global_error(LoginErrorPayload::unavailable(format!(
            "login client init failed: {err}"
        )));
        STATUS_UNAVAILABLE
    })?;
    let mut registry = lock(&ATTEMPTS);
    let id = registry.last_id.checked_add(1).ok_or_else(|| {
        set_global_error(LoginErrorPayload::protocol("login attempt id overflow"));
        STATUS_PROTOCOL
    })?;
    let generation = registry.generation.wrapping_add(1);
    registry.last_id = id;
    registry.generation = generation;
    let state = AttemptState {
        generation,
        client,
        cancellation: CancellationToken::new(),
        task_abort: None,
        mobile_qr: None,
        mobile_failure_code: None,
        qrsig: None,
        events: VecDeque::new(),
        last_error: None,
    };
    registry.slots.insert(id, Arc::new(Mutex::new(Some(state))));
    Ok(id)
}

fn attempt_cancel_impl(id: jlong) -> Result<jlong, jlong> {
    let Some(slot) = lookup_attempt(id) else {
        set_global_error(LoginErrorPayload::protocol("invalid login attempt"));
        return Err(STATUS_PROTOCOL);
    };
    let mut guard = lock(&slot);
    let Some(state) = guard.as_mut() else {
        set_global_error(LoginErrorPayload::protocol("invalid login attempt"));
        return Err(STATUS_PROTOCOL);
    };
    state.cancellation.cancel();
    state.events.clear();
    state.mobile_qr = None;
    state.qrsig = None;
    state.last_error = Some(LoginErrorPayload::new(
        "cancelled", Some(STATUS_CANCELLED), None, false, "登录已取消",
    ));
    if let Some(abort) = state.task_abort.take() {
        abort.abort();
    }
    Ok(LOGIN_OK)
}

fn attempt_destroy_impl(id: jlong) -> jlong {
    if let Some(slot) = lookup_attempt(id) {
        let mut guard = lock(&slot);
        if let Some(mut state) = guard.take() {
            state.cancellation.cancel();
            if let Some(abort) = state.task_abort.take() {
                abort.abort();
            }
            drop(state.qrsig.take());
            state.events.clear();
            state.last_error = None;
            drop(state);
        }
        lock(&ATTEMPTS).slots.remove(&id);
    }
    LOGIN_OK
}

fn poll_events_impl(id: jlong) -> String {
    let Some(slot) = lookup_attempt(id) else {
        return "[]".to_owned();
    };
    let drained: Vec<LoginEvent> = {
        let mut guard = lock(&slot);
        let Some(state) = guard.as_mut() else {
            return "[]".to_owned();
        };
        state.events.drain(..).collect()
    };
    if drained.is_empty() {
        return "[]".to_owned();
    }
    serde_json::to_string(&drained).unwrap_or_else(|_| "[]".to_owned())
}

fn boundary_status(env: &JNIEnv, operation: impl FnOnce() -> Result<jlong, jlong>) -> jlong {
    let result = catch_unwind(AssertUnwindSafe(operation)).unwrap_or_else(|_| {
        set_global_error(LoginErrorPayload::protocol("panic in login jni boundary"));
        Err(STATUS_PROTOCOL)
    });
    if result.is_err() {
        let _ = env.exception_clear();
    }
    result.unwrap_or_else(|status| status)
}

fn boundary_status_mut(
    env: &mut JNIEnv,
    operation: impl FnOnce(&mut JNIEnv) -> Result<jlong, jlong>,
) -> jlong {
    let result = catch_unwind(AssertUnwindSafe(|| operation(env))).unwrap_or_else(|_| {
        let _ = env.exception_clear();
        set_global_error(LoginErrorPayload::protocol("panic in login jni boundary"));
        Err(STATUS_PROTOCOL)
    });
    if result.is_err() {
        let _ = env.exception_clear();
    }
    result.unwrap_or_else(|status| status)
}

pub(crate) fn parse_credential_json(raw: &str) -> Result<Credential, LoginErrorPayload> {
    if raw.trim().is_empty() {
        return Err(LoginErrorPayload::protocol("empty credential json"));
    }
    // 严格不回传原始输入或 serde 片段，防止错误槽泄露凭据字段值。
    serde_json::from_str::<Credential>(raw)
        .map_err(|_| LoginErrorPayload::protocol("invalid credential json"))
}

pub(crate) fn validate_credential_for_check(cred: &Credential) -> Result<(), LoginErrorPayload> {
    if cred.musicid <= 0 && cred.str_musicid.trim().is_empty() {
        return Err(LoginErrorPayload::protocol(
            "missing required credential field: musicid",
        ));
    }
    if cred.musickey.trim().is_empty() {
        return Err(LoginErrorPayload::protocol(
            "missing required credential field: musickey",
        ));
    }
    Ok(())
}

pub(crate) fn validate_credential_for_refresh(cred: &Credential) -> Result<(), LoginErrorPayload> {
    validate_credential_for_check(cred)?;
    if cred.openid.trim().is_empty() {
        return Err(LoginErrorPayload::protocol(
            "missing required refresh field: openid",
        ));
    }
    if cred.refresh_token.trim().is_empty() {
        return Err(LoginErrorPayload::protocol(
            "missing required refresh field: refresh_token",
        ));
    }
    if cred.refresh_key.trim().is_empty() {
        return Err(LoginErrorPayload::protocol(
            "missing required refresh field: refresh_key",
        ));
    }
    if cred.login_type == 1 && cred.unionid.trim().is_empty() {
        return Err(LoginErrorPayload::protocol(
            "missing required refresh field: unionid",
        ));
    }
    Ok(())
}

fn refresh_parsed_credential_with_client(
    rt: &tokio::runtime::Runtime,
    client: &Client,
    cred: &Credential,
) -> Result<String, (jlong, LoginErrorPayload)> {
    let refreshed = rt
        .block_on(client.login.refresh_credential(Some(cred)))
        .map_err(|err| map_qm_error(&err))?;
    if (refreshed.musicid <= 0 && refreshed.str_musicid.trim().is_empty())
        || refreshed.musickey.trim().is_empty()
    {
        return Err((
            STATUS_PROTOCOL,
            LoginErrorPayload::protocol("refresh returned incomplete credential"),
        ));
    }
    serde_json::to_string(&refreshed).map_err(|_| {
        (
            STATUS_PROTOCOL,
            LoginErrorPayload::protocol("failed to serialize refreshed credential"),
        )
    })
}

#[allow(dead_code)]
pub(crate) fn refresh_credential_with_client(
    rt: &tokio::runtime::Runtime,
    client: &Client,
    raw_json: &str,
) -> Result<String, (jlong, LoginErrorPayload)> {
    let cred = parse_credential_json(raw_json).map_err(|payload| (STATUS_PROTOCOL, payload))?;
    validate_credential_for_refresh(&cred).map_err(|payload| (STATUS_PROTOCOL, payload))?;
    refresh_parsed_credential_with_client(rt, client, &cred)
}

fn check_expired_parsed_with_client(
    rt: &tokio::runtime::Runtime,
    client: &Client,
    cred: &Credential,
) -> Result<jlong, (jlong, LoginErrorPayload)> {
    let expired = rt
        .block_on(client.login.check_expired(Some(cred)))
        .map_err(|err| map_qm_error(&err))?;
    Ok(if expired {
        LOGIN_CHECK_EXPIRED
    } else {
        LOGIN_OK
    })
}

#[allow(dead_code)]
pub(crate) fn check_expired_with_client(
    rt: &tokio::runtime::Runtime,
    client: &Client,
    raw_json: &str,
) -> Result<jlong, (jlong, LoginErrorPayload)> {
    let cred = parse_credential_json(raw_json).map_err(|payload| (STATUS_PROTOCOL, payload))?;
    validate_credential_for_check(&cred).map_err(|payload| (STATUS_PROTOCOL, payload))?;
    check_expired_parsed_with_client(rt, client, &cred)
}

fn new_stateless_login_client() -> Result<Client, (jlong, LoginErrorPayload)> {
    Client::new(None, Some(Platform::Android)).map_err(|err| {
        (
            STATUS_UNAVAILABLE,
            LoginErrorPayload::unavailable(format!("login client init failed: {err}")),
        )
    })
}

fn boundary_string(env: &mut JNIEnv, operation: impl FnOnce(&mut JNIEnv) -> String) -> jstring {
    let text = catch_unwind(AssertUnwindSafe(|| operation(env))).unwrap_or_else(|_| {
        let _ = env.exception_clear();
        set_global_error(LoginErrorPayload::protocol("panic in login jni boundary"));
        String::new()
    });
    match env.new_string(&text) {
        Ok(jstr) => jstr.into_raw(),
        Err(_) => {
            let _ = env.exception_clear();
            env.new_string("")
                .map(JString::into_raw)
                .unwrap_or(std::ptr::null_mut())
        }
    }
}

fn read_jstring(env: &mut JNIEnv, input: &JString) -> Result<String, LoginErrorPayload> {
    if input.is_null() {
        return Err(LoginErrorPayload::protocol("null string argument"));
    }
    let text = env
        .get_string(input)
        .map(String::from)
        .map_err(|_| LoginErrorPayload::protocol("failed to read string argument"))?;
    if env.exception_check().unwrap_or(true) {
        let _ = env.exception_clear();
        return Err(LoginErrorPayload::protocol("pending jni exception"));
    }
    Ok(text)
}

fn read_secret_jstring(
    env: &mut JNIEnv,
    input: &JString,
) -> Result<Zeroizing<String>, LoginErrorPayload> {
    read_jstring(env, input).map(Zeroizing::new)
}

// ---------------------------------------------------------------------------
// JNI 导出：真实落地（attempt 生命周期 + 事件抽干 + 错误槽 + 纯构造三件）
// ---------------------------------------------------------------------------

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeLoginBindings_loginAttemptCreate(
    env: JNIEnv,
    _receiver: JObject,
) -> jlong {
    boundary_status(&env, attempt_create_impl)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeLoginBindings_loginAttemptCancel(
    env: JNIEnv,
    _receiver: JObject,
    attempt: jlong,
) -> jlong {
    boundary_status(&env, || attempt_cancel_impl(attempt))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeLoginBindings_loginAttemptDestroy(
    env: JNIEnv,
    _receiver: JObject,
    attempt: jlong,
) -> jlong {
    boundary_status(&env, || Ok(attempt_destroy_impl(attempt)))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeLoginBindings_loginPollEvents(
    mut env: JNIEnv,
    _receiver: JObject,
    attempt: jlong,
) -> jstring {
    boundary_string(&mut env, |_| poll_events_impl(attempt))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeLoginBindings_loginLastError(
    mut env: JNIEnv,
    _receiver: JObject,
    attempt: jlong,
) -> jstring {
    boundary_string(&mut env, |_| {
        take_error(attempt)
            .map(|payload| payload.to_json())
            .unwrap_or_default()
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeLoginBindings_loginOAuthAuthorizeUrl(
    mut env: JNIEnv,
    _receiver: JObject,
    state_hex32: JString,
) -> jstring {
    boundary_string(&mut env, |env| {
        let state = match read_jstring(env, &state_hex32) {
            Ok(s) => s,
            Err(err) => {
                set_global_error(err);
                return String::new();
            }
        };
        match LoginApi::build_oauth_mobile_authorize_url(OAuthLoginProvider::Qq, &state) {
            Ok(Some(url)) => url.to_string(),
            Ok(None) => {
                set_global_error(LoginErrorPayload::protocol(
                    "mobile oauth authorize url unavailable",
                ));
                String::new()
            }
            Err(err) => {
                let (_, payload) = map_qm_error(&err);
                set_global_error(payload);
                String::new()
            }
        }
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeLoginBindings_loginOAuthCallbackContract(
    mut env: JNIEnv,
    _receiver: JObject,
) -> jstring {
    boundary_string(&mut env, |_| {
        let contract = oauth_callback_contract(OAuthLoginProvider::Qq);
        let url_prefix = oauth_callback_url_prefix(OAuthLoginProvider::Qq);
        let dto = OAuthCallbackContractJson {
            host: contract.host,
            path: contract.path,
            login_type: contract.login_type,
            surl: contract.surl,
            url_prefix,
        };
        serde_json::to_string(&dto).unwrap_or_else(|_| {
            set_global_error(LoginErrorPayload::protocol(
                "failed to serialize oauth callback contract",
            ));
            String::new()
        })
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeLoginBindings_loginMobileQrLaunchUrl(
    mut env: JNIEnv,
    _receiver: JObject,
    qrcode_id: JString,
) -> jstring {
    boundary_string(&mut env, |env| {
        let identifier = match read_jstring(env, &qrcode_id) {
            Ok(s) => s,
            Err(err) => {
                set_global_error(err);
                return String::new();
            }
        };
        match mobile_qr_launch_url(&identifier) {
            Ok(url) => url,
            Err(err) => {
                let (_, payload) = map_qm_error(&err);
                set_global_error(payload);
                String::new()
            }
        }
    })
}

// 出码、MQTT 与 OAuth 换票共用一个在飞槽。持锁登记中止句柄，释放锁后才能等待任务。
type AttemptResult<T> = Result<T, (jlong, LoginErrorPayload)>;

fn attempt_protocol(message: &str) -> (jlong, LoginErrorPayload) {
    (STATUS_PROTOCOL, LoginErrorPayload::protocol(message))
}

fn mobile_error(error: &QmError) -> (jlong, LoginErrorPayload) {
    let (status, mut payload) = map_qm_error(error);
    // 上游 MQTT 将拒绝、协议错误和断流均包装为 Network(Other)。
    // 仅对明确的 I/O 断流放行重订，未知错误、TLS 与服务端拒绝均停止。
    if let QmError::Network(net) = error
        && net.kind == NetworkErrorKind::Other
    {
        payload.retryable = net.message.contains("IO error:")
            && !net.message.contains("certificate")
            && !net.message.contains("TLS");
    }
    payload.message = "移动扫码失败".to_owned();
    (status, payload)
}

fn attempt_task<T, F, U>(
    id: jlong,
    prepare: impl FnOnce(&AttemptState) -> AttemptResult<F>,
    commit: impl FnOnce(&mut AttemptState, T) -> AttemptResult<U>,
) -> Result<U, jlong>
where
    F: Future<Output = T> + Send + 'static,
    T: Send + 'static,
{
    let slot = lookup_attempt(id).ok_or(STATUS_CANCELLED)?;
    let rt = ensure_runtime().map_err(|payload| {
        if let Some(state) = lock(&slot).as_mut() {
            state.last_error = Some(payload);
        }
        STATUS_UNAVAILABLE
    })?;
    let (generation, task) = {
        let mut guard = lock(&slot);
        let state = guard.as_mut().ok_or(STATUS_CANCELLED)?;
        if state.cancellation.is_cancelled() {
            return Err(STATUS_CANCELLED);
        }
        if state.task_abort.is_some() {
            state.last_error = Some(LoginErrorPayload::protocol("登录任务正在执行"));
            return Err(STATUS_PROTOCOL);
        }
        state.last_error = None;
        state.mobile_failure_code = None;
        let future = prepare(state).map_err(|(status, payload)| {
            state.last_error = Some(payload);
            status
        })?;
        let task = rt.spawn(future);
        state.task_abort = Some(task.abort_handle());
        (state.generation, task)
    };
    let result = rt.block_on(task);
    // abort 不保证能抢在已就绪的 future 前完成。重新按编号查槽，同锁验代次并发布。
    let slot = lookup_attempt(id).ok_or(STATUS_CANCELLED)?;
    let mut guard = lock(&slot);
    let state = guard.as_mut().ok_or(STATUS_CANCELLED)?;
    if state.generation != generation || state.cancellation.is_cancelled() {
        return Err(STATUS_CANCELLED);
    }
    state.task_abort = None;
    result
        .map_err(|_| attempt_protocol("登录任务异常结束"))
        .and_then(|value| commit(state, value))
        .map_err(|(status, payload)| {
            state.last_error = Some(payload);
            status
        })
}

fn mobile_create(id: jlong) -> Result<String, jlong> {
    attempt_task(
        id,
        |state| {
            if state.mobile_qr.is_some() || state.qrsig.is_some() {
                return Err(attempt_protocol("本次尝试已有二维码"));
            }
            let client = state.client.clone();
            // QQ 音乐 App 接力使用 PC 会话。钉版以 QR 类型同时选择建码和换票平台，
            // 不改共享尝试的默认平台，避免波及 OAuth 与 ptlogin。
            Ok(async move { client.login.get_pc_qr().await })
        },
        |state, result| {
            let qr = result.map_err(|err| mobile_error(&err))?;
            let json = serde_json::json!({
                "qrcodeId": qr.identifier,
                "imagePngBase64": STANDARD.encode(&qr.data),
                "mime": qr.mimetype,
            });
            state.mobile_qr = Some(qr);
            Ok(json.to_string())
        },
    )
}

type Observer = Arc<dyn Fn(MobileLoginEvent) + Send + Sync>;

fn mobile_progress(id: jlong, generation: u64, event: MobileLoginEvent) {
    use MobileLoginEvent::*;
    // CredentialsParsed 后紧接 Exchanging；终态统一用返回值补齐凭据或错误码。
    if let Some(slot) = lookup_attempt(id)
        && let Some(state) = lock(&slot).as_mut()
        && state.generation == generation
        && !state.cancellation.is_cancelled()
        && state.task_abort.is_some()
    {
        match event {
            Connected | Subscribed | Scanned | Exchanging => {
                if event == Exchanging {
                    // 已开始库内换票，即使写请求断流也不允许重订同一码。
                    state.mobile_qr = None;
                }
                state.push_event(LoginEvent::from_mobile_event(event, None));
            }
            Failure { code } => state.mobile_failure_code = code,
            CredentialsParsed | Exchanged | Refused | Expired => {}
        }
    }
}

fn mobile_outcome(results: qqmusic_api::Result<Vec<QRLoginResult>>) -> qqmusic_api::Result<Credential> {
    let reason = match results?.pop() {
        Some(QRLoginResult { event: QRCodeLoginEvents::Done, credential }) => {
            if let Some(cred) = credential
                && validate_credential_for_check(&cred).is_ok()
            {
                return Ok(cred);
            }
            QrLoginReason::MissingCredential
        }
        Some(item) if item.event == QRCodeLoginEvents::Refuse => QrLoginReason::Refused,
        Some(item) if item.event == QRCodeLoginEvents::Timeout => QrLoginReason::Timeout,
        _ => QrLoginReason::FlowEnded,
    };
    Err(QmError::QrLogin { reason })
}

pub(crate) fn mobile_run<F>(
    id: jlong,
    timeout_ms: jlong,
    source: impl FnOnce(Client, QR, Duration, Observer) -> F,
) -> Result<jlong, jlong>
where
    F: Future<Output = qqmusic_api::Result<Vec<QRLoginResult>>> + Send + 'static,
{
    attempt_task(
        id,
        |state| {
            if timeout_ms <= 0 {
                return Err(attempt_protocol("扫码时限无效"));
            }
            let qr = state.mobile_qr.clone().ok_or_else(|| attempt_protocol("尚未出码"))?;
            let generation = state.generation;
            let observer = Arc::new(move |event| mobile_progress(id, generation, event));
            Ok(source(state.client.clone(), qr, Duration::from_millis(timeout_ms as u64), observer))
        },
        |state, result| {
            use MobileLoginEvent::*;
            match mobile_outcome(result) {
                Ok(cred) => {
                    state.mobile_qr = None;
                    state.push_event(LoginEvent::from_mobile_event(Exchanged, Some(cred)));
                    Ok(LOGIN_OK)
                }
                Err(err) => {
                    let (status, mut payload) = mobile_error(&err);
                    if state.mobile_qr.is_none() || matches!(payload.code, Some(429 | 451)) {
                        payload.retryable = false;
                    }
                    if let Some(code) = state.mobile_failure_code.take() {
                        payload.code = Some(code);
                    }
                    let event = match err {
                        QmError::QrLogin { reason: QrLoginReason::Refused } => Refused,
                        QmError::QrLogin { reason: QrLoginReason::Timeout } => Expired,
                        _ => Failure { code: payload.code },
                    };
                    if status != STATUS_NETWORK || !payload.retryable {
                        state.mobile_qr = None;
                    }
                    if status != STATUS_CANCELLED {
                        state.push_event(LoginEvent::from_mobile_event(event, None));
                    }
                    Err((status, payload))
                }
            }
        },
    )
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeLoginBindings_loginMobileQrCreate(
    mut env: JNIEnv,
    _receiver: JObject,
    attempt: jlong,
) -> jstring {
    boundary_string(&mut env, |_| mobile_create(attempt).unwrap_or_default())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeLoginBindings_loginMobileQrRun(
    env: JNIEnv,
    _receiver: JObject,
    attempt: jlong,
    timeout_ms: jlong,
) -> jlong {
    boundary_status(&env, || {
        mobile_run(attempt, timeout_ms, |client, qr, timeout, observer| async move {
            client.login.checking_mobile_qrcode_observed(&qr, timeout, observer).await
        })
    })
}

fn epoch_ms() -> AttemptResult<u64> {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .ok()
        .and_then(|duration| u64::try_from(duration.as_millis()).ok())
        .ok_or_else(|| attempt_protocol("扫码时间无效"))
}

fn desktop_error(err: QmError) -> (jlong, LoginErrorPayload) {
    let (status, mut payload) = map_qm_error(&err);
    payload.message = "桌面扫码失败".into();
    (status, payload)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeLoginBindings_loginDesktopQrCreate(
    mut env: JNIEnv,
    _receiver: JObject,
    attempt: jlong,
) -> jstring {
    boundary_string(&mut env, |_| {
        attempt_task(
            attempt,
            |state| {
                if state.mobile_qr.is_some() || state.qrsig.is_some() {
                    return Err(attempt_protocol("本次尝试已有二维码"));
                }
                let now = epoch_ms()?;
                let client = state.client.clone();
                let cancellation = state.cancellation.clone();
                Ok(async move {
                    let qr = create_desktop_qr(&client, now, cancellation).await?;
                    // 在任务返回前包裹秘密，取消导致整个返回值被丢弃时也会清零。
                    Ok((Zeroizing::new(qr.qrsig), qr.image, qr.mime_type, qr.expires_at_ms))
                })
            },
            |state, result| {
                let (secret, image, mime, expires_at) = result.map_err(desktop_error)?;
                let json = serde_json::json!({
                    "imagePngBase64": STANDARD.encode(image),
                    "mime": mime,
                    "expiresAtMs": expires_at,
                });
                state.qrsig = Some(secret);
                Ok(json.to_string())
            },
        )
        .unwrap_or_default()
    })
}

#[derive(Serialize)]
#[serde(tag = "status")]
enum DesktopResult<'a> {
    WaitingScan,
    WaitingConfirm,
    Expired,
    Rejected,
    Confirmed { session: &'a Credential },
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeLoginBindings_loginDesktopQrPoll(
    mut env: JNIEnv,
    _receiver: JObject,
    attempt: jlong,
) -> jstring {
    boundary_string(&mut env, |_| {
        attempt_task(
            attempt,
            |state| {
                let secret = state.qrsig.clone().ok_or_else(|| attempt_protocol("尚未出码"))?;
                let now = epoch_ms()?;
                let client = state.client.clone();
                let cancellation = state.cancellation.clone();
                Ok(async move { poll_desktop_qr(&client, &secret, now, cancellation).await })
            },
            |state, result| {
                let poll = result.map_err(desktop_error)?;
                let reply = match &poll {
                    DesktopQrPoll::WaitingForScan => DesktopResult::WaitingScan,
                    DesktopQrPoll::WaitingForConfirmation => DesktopResult::WaitingConfirm,
                    DesktopQrPoll::Expired => DesktopResult::Expired,
                    DesktopQrPoll::Rejected => DesktopResult::Rejected,
                    DesktopQrPoll::Confirmed(session) => DesktopResult::Confirmed {
                        session: &session.credential,
                    },
                };
                // 终态同锁消费，绝不缓存会话或把门面返回的 Cookie 写入事件队列。
                if !matches!(reply, DesktopResult::WaitingScan | DesktopResult::WaitingConfirm) {
                    state.qrsig = None;
                }
                serde_json::to_string(&reply).map_err(|_| attempt_protocol("扫码结果序列化失败"))
            },
        )
        .unwrap_or_default()
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeLoginBindings_loginOAuthExchange(
    mut env: JNIEnv,
    _receiver: JObject,
    attempt: jlong,
    code: JString,
    cookie_header: JString,
    now_ms: jlong,
) -> jstring {
    boundary_string(&mut env, |env| {
        attempt_task(
            attempt,
            |state| {
                let read_error = |payload| (STATUS_PROTOCOL, payload);
                let code = read_secret_jstring(env, &code).map_err(read_error)?;
                let cookies = read_secret_jstring(env, &cookie_header).map_err(read_error)?;
                // 库将空值视为删除。只有分隔符或空值时也不能发出空 Cookie。
                let has_cookie = cookies.split(';').any(|part| {
                    part.split_once('=').is_some_and(|(_, value)| !value.trim().is_empty())
                });
                if code.trim().is_empty() || !has_cookie {
                    return Err(attempt_protocol("缺少授权码或本次登录 Cookie"));
                }
                let now_ms = u64::try_from(now_ms).map_err(|_| attempt_protocol("换票时间无效"))?;
                let client = state.client.clone();
                let cancellation = state.cancellation.clone();
                Ok(async move {
                    let request = OAuthExchange {
                        provider: OAuthLoginProvider::Qq,
                        code: &code,
                        cookie_header: &cookies,
                        // 移动授权没有预先解析的防伪令牌，按库契约省略该可选字段。
                        gtk: None,
                        now_ms,
                    };
                    exchange_oauth_code(&client, request, cancellation).await
                })
            },
            |_, result| {
                let session = result.map_err(|err| {
                    let (status, mut payload) = map_qm_error(&err);
                    payload.message = "授权换票失败".to_owned();
                    // 授权码可能已被消费，同一尝试不重放。
                    payload.retryable = false;
                    (status, payload)
                })?;
                serde_json::to_string(&ExchangeJson {
                    credential: session.credential,
                    cookie_header: session.cookie_header,
                    expires_at_ms: session.expires_at_ms,
                })
                .map_err(|_| attempt_protocol("换票结果序列化失败"))
            },
        )
        .unwrap_or_default()
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeLoginBindings_loginRefresh(
    mut env: JNIEnv,
    _receiver: JObject,
    credential_json: JString,
) -> jstring {
    boundary_string(&mut env, |env| {
        let raw_cred = match read_secret_jstring(env, &credential_json) {
            Ok(s) => s,
            Err(err) => {
                set_global_error(err);
                return String::new();
            }
        };
        // 先完成解析与关键字段校验，非法输入绝不构造网络客户端或发起请求。
        let parsed = match parse_credential_json(&raw_cred) {
            Ok(c) => c,
            Err(err) => {
                set_global_error(err);
                return String::new();
            }
        };
        if let Err(err) = validate_credential_for_refresh(&parsed) {
            set_global_error(err);
            return String::new();
        }
        let rt = match ensure_runtime() {
            Ok(rt) => rt,
            Err(err) => {
                set_global_error(err);
                return String::new();
            }
        };
        let client = match new_stateless_login_client() {
            Ok(c) => c,
            Err((_, err)) => {
                set_global_error(err);
                return String::new();
            }
        };
        match refresh_parsed_credential_with_client(rt, &client, &parsed) {
            Ok(refreshed_json) => refreshed_json,
            Err((_, payload)) => {
                set_global_error(payload);
                String::new()
            }
        }
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeLoginBindings_loginCheckExpired(
    mut env: JNIEnv,
    _receiver: JObject,
    credential_json: JString,
) -> jlong {
    boundary_status_mut(&mut env, |env| {
        let raw_cred = match read_secret_jstring(env, &credential_json) {
            Ok(s) => s,
            Err(err) => {
                set_global_error(err);
                return Err(STATUS_PROTOCOL);
            }
        };
        // 先完成解析与关键字段校验，非法输入绝不构造网络客户端或发起请求。
        let parsed = match parse_credential_json(&raw_cred) {
            Ok(c) => c,
            Err(err) => {
                set_global_error(err);
                return Err(STATUS_PROTOCOL);
            }
        };
        if let Err(err) = validate_credential_for_check(&parsed) {
            set_global_error(err);
            return Err(STATUS_PROTOCOL);
        }
        let rt = ensure_runtime().map_err(|err| {
            set_global_error(err);
            STATUS_UNAVAILABLE
        })?;
        let client = new_stateless_login_client().map_err(|(status, err)| {
            set_global_error(err);
            status
        })?;
        check_expired_parsed_with_client(rt, &client, &parsed).map_err(|(status, payload)| {
            set_global_error(payload);
            status
        })
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_my_elyms_music_rustbridge_NativeLoginBindings_loginLogout(
    mut env: JNIEnv,
    _receiver: JObject,
    credential_json: JString,
) -> jlong {
    boundary_status_mut(&mut env, |env| {
        let invalid = |payload| {
            set_global_error(payload);
            STATUS_PROTOCOL
        };
        let raw = read_secret_jstring(env, &credential_json).map_err(invalid)?;
        let cred = parse_credential_json(&raw).map_err(invalid)?;
        validate_credential_for_check(&cred).map_err(invalid)?;
        if cred.musicid <= 0 || cred.str_musicid() != cred.musicid.to_string() {
            return Err(invalid(LoginErrorPayload::protocol("登出账号无效")));
        }
        let failure = |(status, payload)| {
            set_global_error(payload);
            status
        };
        let rt = ensure_runtime().map_err(|err| failure((STATUS_UNAVAILABLE, err)))?;
        let client = new_stateless_login_client().map_err(failure)?;
        logout_with_client(rt, &client, &cred).map_err(failure)
    })
}

pub(crate) fn logout_with_client(
    rt: &tokio::runtime::Runtime,
    client: &Client,
    cred: &Credential,
) -> AttemptResult<jlong> {
    rt.block_on(client.login.logout(Some(cred))).map_err(|err| {
        let (status, mut payload) = map_qm_error(&err);
        payload.message = "服务端登出失败".into();
        payload.retryable = false;
        (status, payload)
    })?;
    Ok(LOGIN_OK)
}
