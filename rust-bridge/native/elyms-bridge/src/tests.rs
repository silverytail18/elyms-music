// SPDX-License-Identifier: GPL-3.0-or-later

use std::sync::LazyLock;

use super::login::{
    Java_my_elyms_music_rustbridge_NativeLoginBindings_loginAttemptCancel as login_attempt_cancel,
    Java_my_elyms_music_rustbridge_NativeLoginBindings_loginAttemptCreate as login_attempt_create,
    Java_my_elyms_music_rustbridge_NativeLoginBindings_loginAttemptDestroy as login_attempt_destroy,
    Java_my_elyms_music_rustbridge_NativeLoginBindings_loginCheckExpired as login_check_expired,
    Java_my_elyms_music_rustbridge_NativeLoginBindings_loginDesktopQrCreate as login_desktop_qr_create,
    Java_my_elyms_music_rustbridge_NativeLoginBindings_loginDesktopQrPoll as login_desktop_qr_poll,
    Java_my_elyms_music_rustbridge_NativeLoginBindings_loginLastError as login_last_error,
    Java_my_elyms_music_rustbridge_NativeLoginBindings_loginLogout as login_logout,
    Java_my_elyms_music_rustbridge_NativeLoginBindings_loginMobileQrCreate as login_mobile_qr_create,
    Java_my_elyms_music_rustbridge_NativeLoginBindings_loginMobileQrLaunchUrl as login_mobile_qr_launch_url,
    Java_my_elyms_music_rustbridge_NativeLoginBindings_loginMobileQrRun as login_mobile_qr_run,
    Java_my_elyms_music_rustbridge_NativeLoginBindings_loginOAuthAuthorizeUrl as login_oauth_authorize_url,
    Java_my_elyms_music_rustbridge_NativeLoginBindings_loginOAuthCallbackContract as login_oauth_callback_contract,
    Java_my_elyms_music_rustbridge_NativeLoginBindings_loginOAuthExchange as login_oauth_exchange,
    Java_my_elyms_music_rustbridge_NativeLoginBindings_loginPollEvents as login_poll_events,
    Java_my_elyms_music_rustbridge_NativeLoginBindings_loginRefresh as login_refresh,
    LOGIN_CHECK_EXPIRED, LOGIN_OK, LoginErrorPayload, LoginEvent, STATUS_CANCELLED,
    STATUS_CREDENTIAL_EXPIRED, STATUS_CREDENTIAL_REFRESH, STATUS_LOGIN_BUSINESS, STATUS_NETWORK,
    STATUS_PROTOCOL, STATUS_QR_FLOW, check_expired_with_client, lookup_attempt, map_qm_error,
    push_attempt_event, refresh_credential_with_client, store_attempt_qrsig,
};
use super::{
    INVALID_INPUT, INVALID_SESSION, Java_my_elyms_music_rustbridge_NativeBindings_create as create,
    Java_my_elyms_music_rustbridge_NativeBindings_destroy as destroy,
    Java_my_elyms_music_rustbridge_NativeBindings_process as process, OK,
};
use jni::objects::{JByteArray, JObject, JString};
use jni::sys::jstring;
use jni::{InitArgsBuilder, JNIEnv, JNIVersion, JavaVM};
use qqmusic_api::modules::login::MobileLoginEvent;
use qqmusic_api::{Credential, QmError, QrLoginReason};
use zeroize::Zeroizing;

// Serialize the whole JNI write/read/clear sequence for attempt 0 only.
// Positive attempts have independent error slots and can still run in parallel.
static GLOBAL_ERROR_TEST_LOCK: std::sync::Mutex<()> = std::sync::Mutex::new(());

static TEST_VM: LazyLock<JavaVM> = LazyLock::new(|| {
    let args = InitArgsBuilder::new()
        .version(JNIVersion::V8)
        .option("-Xcheck:jni")
        .build()
        .unwrap();
    JavaVM::new(args).unwrap()
});

fn read_returned_jstring(env: &mut JNIEnv, raw: jstring) -> String {
    assert!(!raw.is_null(), "JNI string return must not be null");
    // SAFETY: `raw` is a fresh local reference returned by a JNI entry in this thread.
    let jstr = unsafe { JString::from_raw(raw) };
    let text: String = env.get_string(&jstr).unwrap().into();
    assert!(!env.exception_check().unwrap());
    text
}

fn new_jstring<'local>(env: &mut JNIEnv<'local>, s: &str) -> JString<'local> {
    env.new_string(s).unwrap()
}

#[test]
fn synthetic_jni_round_trip() {
    let env = TEST_VM.attach_current_thread().unwrap();
    let current = || TEST_VM.get_env().unwrap();
    let array = |bytes: &[u8]| env.byte_array_from_slice(bytes).unwrap();
    let open = |bytes: &[u8]| create(current(), JObject::null(), array(bytes));
    let close = |id| destroy(current(), JObject::null(), id);
    let apply = |id, offset, bytes: &[u8]| {
        let block = array(bytes);
        let arg = JByteArray::from(env.new_local_ref(&block).unwrap());
        let status = process(current(), JObject::null(), id, offset, arg);
        (status, env.convert_byte_array(block).unwrap())
    };

    assert_eq!(open(&[]), INVALID_INPUT);
    assert_eq!(
        create(current(), JObject::null(), JByteArray::default()),
        INVALID_INPUT
    );
    assert_eq!(close(0), OK);
    assert_eq!(close(i64::MAX), OK);
    assert_eq!(apply(0, 0, &[1]).0, INVALID_SESSION);
    assert_eq!(apply(i64::MAX, 0, &[1]).0, INVALID_SESSION);

    // 纯算术生成，无文件、网络或真实材料。覆盖分派两侧和多个分段边界。
    let plain: Vec<u8> = (0..33_001).map(|i| (i * 13 + 9) as u8).collect();
    for size in [300, 301] {
        let material: Vec<u8> = (0..size).map(|i| (i * 29 + 7) as u8).collect();
        let id = open(&material);
        assert!(id > 0);
        assert_eq!(apply(id, -1, &[7]), (INVALID_INPUT, vec![7]));
        assert_eq!(apply(id, 0, &[]).0, INVALID_INPUT);
        assert_eq!(apply(id, i64::MAX, &[7]).0, INVALID_INPUT);
        assert_eq!(apply(id, i64::MAX - 1, &[7]).0, OK);
        assert_eq!(
            process(current(), JObject::null(), id, 0, JByteArray::default()),
            INVALID_INPUT
        );
        let (status, encrypted) = apply(id, 0, &plain);
        assert_eq!(status, OK);
        assert!(encrypted != plain);

        let second = open(&material);
        assert!(second > id);
        let pending = super::lookup(id).unwrap();
        assert_eq!(close(id), OK);
        assert!(super::lock(&pending).is_none());
        assert_eq!(close(id), OK);
        assert_eq!(apply(id, 0, &[1]).0, INVALID_SESSION);

        // 倒序分块，并重新读取重叠区间，避免依靠隐含游标通过测试。
        let cuts = [0, 117, 137, 5093, 5127, 13901, 32761, plain.len()];
        for w in cuts
            .windows(2)
            .rev()
            .chain(std::iter::once(&[83, 5297][..]))
        {
            let (start, end) = (w[0], w[1]);
            let (status, decoded) = apply(second, start as i64, &encrypted[start..end]);
            assert_eq!(status, OK);
            assert!(decoded == plain[start..end]);
        }
        assert_eq!(close(second), OK);
        assert!(!env.exception_check().unwrap());
    }
}

#[test]
fn login_attempt_lifecycle_cancel_destroy_and_qrsig_cleanup() {
    let _guard = GLOBAL_ERROR_TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let _guard = TEST_VM.attach_current_thread().unwrap();
    let current = || TEST_VM.get_env().unwrap();

    // 创建两个独立 attempt，确认编号递增且各自拥有独立 CancellationToken
    let first = login_attempt_create(current(), JObject::null());
    let second = login_attempt_create(current(), JObject::null());
    assert!(first > 0);
    assert!(second > first);

    let first_slot = lookup_attempt(first).unwrap();
    let second_slot = lookup_attempt(second).unwrap();
    assert!(store_attempt_qrsig(first, Zeroizing::new("synthetic-qrsig-1".into())));

    // 取消 first 不影响 second
    assert_eq!(login_attempt_cancel(current(), JObject::null(), first), LOGIN_OK);
    {
        let first_state = first_slot.lock().unwrap();
        assert!(first_state.as_ref().unwrap().cancellation.is_cancelled());
        assert!(first_state.as_ref().unwrap().qrsig.is_none());
        let second_state = second_slot.lock().unwrap();
        assert!(!second_state.as_ref().unwrap().cancellation.is_cancelled());
    }

    // 销毁 first 后槽位清零并从注册表移除，重复销毁幂等返回 OK
    assert_eq!(login_attempt_destroy(current(), JObject::null(), first), LOGIN_OK);
    assert!(first_slot.lock().unwrap().is_none());
    assert!(lookup_attempt(first).is_none());
    assert_eq!(login_attempt_destroy(current(), JObject::null(), first), LOGIN_OK);
    assert_eq!(login_attempt_destroy(current(), JObject::null(), 0), LOGIN_OK);

    // 对已销毁 / 非法 attempt 调用 cancel 返回 -16 且不触发 JNI 异常
    assert_eq!(login_attempt_cancel(current(), JObject::null(), first), STATUS_PROTOCOL);
    assert_eq!(login_attempt_cancel(current(), JObject::null(), -5), STATUS_PROTOCOL);
    let mut env = current();
    let err_raw = login_last_error(current(), JObject::null(), 0);
    let err_json = read_returned_jstring(&mut env, err_raw);
    let parsed: LoginErrorPayload = serde_json::from_str(&err_json).unwrap();
    assert_eq!(parsed.category, "protocol");
    assert_eq!(parsed.code, Some(STATUS_PROTOCOL));

    assert_eq!(login_attempt_destroy(current(), JObject::null(), second), LOGIN_OK);
    assert!(second_slot.lock().unwrap().is_none());
}

#[test]
fn login_event_queue_drain_and_credential_wire_names() {
    let _guard = TEST_VM.attach_current_thread().unwrap();
    let current = || TEST_VM.get_env().unwrap();
    let mut env = current();

    let attempt = login_attempt_create(current(), JObject::null());
    assert!(attempt > 0);

    // 初始队列为空，非阻塞返回 []
    let empty_raw = login_poll_events(current(), JObject::null(), attempt);
    assert_eq!(read_returned_jstring(&mut env, empty_raw), "[]");

    // 注入合成进度事件与终态 Credential，核对抽干顺序与库 Credential serde wire 字段名
    let synthetic_cred = Credential {
        musicid: 123456,
        str_musicid: "123456".into(),
        musickey: "SYNTHETIC_KEY".into(),
        refresh_key: "SYNTHETIC_RKEY".into(),
        refresh_token: "SYNTHETIC_RTOK".into(),
        access_token: "SYNTHETIC_ATOK".into(),
        openid: "SYNTHETIC_OPENID".into(),
        encrypt_uin: "SYNTHETIC_EUIN".into(),
        musickey_create_time: 1_700_000_000,
        key_expires_in: 86_400,
        expired_at: 1_700_086_400,
        login_type: 2,
        ..Default::default()
    };
    assert!(push_attempt_event(
        attempt,
        LoginEvent::from_mobile_event(MobileLoginEvent::Connected, None)
    ));
    assert!(push_attempt_event(
        attempt,
        LoginEvent::from_mobile_event(MobileLoginEvent::Scanned, None)
    ));
    assert!(push_attempt_event(
        attempt,
        LoginEvent::from_mobile_event(MobileLoginEvent::Exchanged, Some(synthetic_cred))
    ));

    let batch_raw = login_poll_events(current(), JObject::null(), attempt);
    let batch_json = read_returned_jstring(&mut env, batch_raw);
    let events: Vec<serde_json::Value> = serde_json::from_str(&batch_json).unwrap();
    assert_eq!(events.len(), 3);
    assert_eq!(events[0]["type"], "connected");
    assert_eq!(events[1]["type"], "scanned");
    assert_eq!(events[2]["type"], "exchanged");
    assert_eq!(events[2]["credential"]["musicid"], 123456);
    assert_eq!(events[2]["credential"]["str_musicid"], "123456");
    assert_eq!(events[2]["credential"]["musickey"], "SYNTHETIC_KEY");
    assert_eq!(events[2]["credential"]["login_type"], 2);
    // 直接反序列化回库 Credential 无损往返
    let roundtrip: Credential = serde_json::from_value(events[2]["credential"].clone()).unwrap();
    assert_eq!(roundtrip.musicid, 123456);
    assert_eq!(roundtrip.musickey, "SYNTHETIC_KEY");
    assert_eq!(roundtrip.expired_at, 1_700_086_400);

    // 抽干后再次 poll 返回 []
    let drained_raw = login_poll_events(current(), JObject::null(), attempt);
    assert_eq!(read_returned_jstring(&mut env, drained_raw), "[]");

    // 销毁后 poll 也安全返回 []
    assert_eq!(login_attempt_destroy(current(), JObject::null(), attempt), LOGIN_OK);
    let after_raw = login_poll_events(current(), JObject::null(), attempt);
    assert_eq!(read_returned_jstring(&mut env, after_raw), "[]");
}

#[test]
fn login_error_slot_clear_on_read_and_uninitialized_calls_rejected() {
    let _guard = GLOBAL_ERROR_TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let _guard = TEST_VM.attach_current_thread().unwrap();
    let current = || TEST_VM.get_env().unwrap();
    let mut env = current();

    let attempt = login_attempt_create(current(), JObject::null());
    assert!(attempt > 0);

    // 初始错误槽为空
    let init_err = read_returned_jstring(&mut env, login_last_error(current(), JObject::null(), attempt));
    assert!(init_err.is_empty());

    // 未出码时本地拒绝轮询，错误取后即清。
    let raw = login_desktop_qr_poll(current(), JObject::null(), attempt);
    assert!(read_returned_jstring(&mut env, raw).is_empty());
    let err1 = read_returned_jstring(&mut env, login_last_error(current(), JObject::null(), attempt));
    let p1: LoginErrorPayload = serde_json::from_str(&err1).unwrap();
    assert_eq!(p1.category, "protocol");
    assert_eq!(p1.code, Some(STATUS_PROTOCOL));
    assert!(p1.reason.is_none());
    assert!(p1.message.contains("尚未出码"));
    // 二次读取即清
    assert!(read_returned_jstring(&mut env, login_last_error(current(), JObject::null(), attempt)).is_empty());

    assert_eq!(login_mobile_qr_run(current(), JObject::null(), attempt, 180_000), STATUS_PROTOCOL);
    let err2 = read_returned_jstring(&mut env, login_last_error(current(), JObject::null(), attempt));
    let p2: LoginErrorPayload = serde_json::from_str(&err2).unwrap();
    assert_eq!(p2.code, Some(STATUS_PROTOCOL));
    assert!(p2.reason.is_none());
    assert!(p2.message.contains("尚未出码"));
    assert!(read_returned_jstring(&mut env, login_last_error(current(), JObject::null(), attempt)).is_empty());

    // 登出入参错误走全局错误槽。
    assert_eq!(
        login_logout(current(), JObject::null(), new_jstring(&mut env, "{}")),
        STATUS_PROTOCOL
    );
    let g3: LoginErrorPayload = serde_json::from_str(&read_returned_jstring(
        &mut env,
        login_last_error(current(), JObject::null(), 0),
    ))
    .unwrap();
    assert!(g3.reason.is_none());
    assert_eq!(g3.code, Some(STATUS_PROTOCOL));
    assert!(read_returned_jstring(&mut env, login_last_error(current(), JObject::null(), 0)).is_empty());

    assert_eq!(login_attempt_destroy(current(), JObject::null(), attempt), LOGIN_OK);
}

#[test]
fn login_pure_constructors_match_upstream_facade() {
    let _guard = GLOBAL_ERROR_TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let _guard = TEST_VM.attach_current_thread().unwrap();
    let current = || TEST_VM.get_env().unwrap();
    let mut env = current();

    // 1. OAuth 移动授权 URL：32 位 hex 合法，非 32 位 hex 失败并写全局错误槽
    let valid_state = "0123456789abcdef0123456789abcdef";
    let url_raw = login_oauth_authorize_url(
        current(),
        JObject::null(),
        new_jstring(&mut env, valid_state),
    );
    let auth_url = read_returned_jstring(&mut env, url_raw);
    assert!(auth_url.starts_with("https://graph.qq.com/oauth2.0/authorize?"));
    assert!(auth_url.contains("display=mobile"));
    assert!(auth_url.contains("client_id=100497308"));
    assert!(auth_url.contains(&format!("state={valid_state}")));

    let bad_url_raw = login_oauth_authorize_url(
        current(),
        JObject::null(),
        new_jstring(&mut env, "not-32-hex"),
    );
    assert!(read_returned_jstring(&mut env, bad_url_raw).is_empty());
    let err_json = read_returned_jstring(&mut env, login_last_error(current(), JObject::null(), 0));
    let parsed: LoginErrorPayload = serde_json::from_str(&err_json).unwrap();
    assert_eq!(parsed.category, "protocol");
    assert_eq!(parsed.code, Some(STATUS_PROTOCOL));

    // 2. OAuth 回调契约 JSON
    let contract_raw = login_oauth_callback_contract(current(), JObject::null());
    let contract_json = read_returned_jstring(&mut env, contract_raw);
    let contract: serde_json::Value = serde_json::from_str(&contract_json).unwrap();
    assert_eq!(contract["host"], "y.qq.com");
    assert_eq!(contract["path"], "/portal/wx_redirect.html");
    assert_eq!(contract["loginType"], "1");
    assert_eq!(contract["surl"], "https://y.qq.com/");
    assert_eq!(
        contract["urlPrefix"],
        "https://y.qq.com/portal/wx_redirect.html"
    );

    // 3. 移动扫码深链构造
    let qr_url_raw = login_mobile_qr_launch_url(
        current(),
        JObject::null(),
        new_jstring(&mut env, "qr_synthetic_42"),
    );
    let qr_url = read_returned_jstring(&mut env, qr_url_raw);
    assert_eq!(
        qr_url,
        "https://y.qq.com/m/client/qr_code_login/authorize.html?qrcode_id=qr_synthetic_42"
    );

    let bad_qr_raw =
        login_mobile_qr_launch_url(current(), JObject::null(), new_jstring(&mut env, ""));
    assert!(read_returned_jstring(&mut env, bad_qr_raw).is_empty());
    let qr_err = read_returned_jstring(&mut env, login_last_error(current(), JObject::null(), 0));
    let qr_parsed: LoginErrorPayload = serde_json::from_str(&qr_err).unwrap();
    assert_eq!(qr_parsed.category, "protocol");
}

#[test]
fn login_registry_and_decrypt_registry_do_not_interfere() {
    let env = TEST_VM.attach_current_thread().unwrap();
    let current = || TEST_VM.get_env().unwrap();

    // 先建立解密会话
    let material: Vec<u8> = (0..301).map(|i| (i * 19 + 5) as u8).collect();
    let decrypt_id = create(
        current(),
        JObject::null(),
        env.byte_array_from_slice(&material).unwrap(),
    );
    assert!(decrypt_id > 0);

    // 创建、取消、销毁多个登录 attempt（涵盖与 decrypt_id 相同数字编号）
    let mut attempts = Vec::new();
    for _ in 0..4 {
        let a = login_attempt_create(current(), JObject::null());
        assert!(a > 0);
        attempts.push(a);
    }
    for &a in &attempts {
        assert_eq!(login_attempt_cancel(current(), JObject::null(), a), LOGIN_OK);
        assert_eq!(login_attempt_destroy(current(), JObject::null(), a), LOGIN_OK);
    }

    // 登录 attempt 全销毁后，解密会话仍完好并正常完成密文往返
    let plain: Vec<u8> = (0..4096).map(|i| (i * 17 + 3) as u8).collect();
    let block = env.byte_array_from_slice(&plain).unwrap();
    let arg1 = JByteArray::from(env.new_local_ref(&block).unwrap());
    assert_eq!(process(current(), JObject::null(), decrypt_id, 0, arg1), OK);
    let cipher = env.convert_byte_array(&block).unwrap();
    assert_ne!(cipher, plain);

    let arg2 = JByteArray::from(env.new_local_ref(&block).unwrap());
    assert_eq!(process(current(), JObject::null(), decrypt_id, 0, arg2), OK);
    let roundtrip = env.convert_byte_array(block).unwrap();
    assert_eq!(roundtrip, plain);

    assert_eq!(destroy(current(), JObject::null(), decrypt_id), OK);
    assert!(!env.exception_check().unwrap());
}

#[test]
fn qm_error_status_mapping_covers_login_codes() {
    assert_eq!(
        map_qm_error(&QmError::CredentialExpired("expired".into())).0,
        STATUS_CREDENTIAL_EXPIRED
    );
    assert_eq!(
        map_qm_error(&QmError::CredentialRefresh("refresh".into())).0,
        STATUS_CREDENTIAL_REFRESH
    );
    assert_eq!(
        map_qm_error(&QmError::Login {
            message: "limited".into(),
            code: 20277
        })
        .0,
        STATUS_LOGIN_BUSINESS
    );
    assert_eq!(
        map_qm_error(&QmError::QrLogin {
            reason: QrLoginReason::Refused
        })
        .0,
        STATUS_QR_FLOW
    );
    assert_eq!(
        map_qm_error(&QmError::Http {
            status: 503,
            body: "secret-body-must-not-echo".into()
        }),
        (
            STATUS_NETWORK,
            LoginErrorPayload {
                category: "network".into(),
                code: Some(503),
                reason: None,
                retryable: true,
                message: "http error: status 503".into(),
            }
        )
    );
    assert_eq!(
        map_qm_error(&QmError::Protocol {
            stage: "oauth",
            message: "bad".into()
        })
        .0,
        STATUS_PROTOCOL
    );
    assert_eq!(
        map_qm_error(&QmError::Network(qqmusic_api::NetworkError {
            kind: qqmusic_api::NetworkErrorKind::Cancelled,
            message: "cancelled".into()
        }))
        .0,
        STATUS_CANCELLED
    );
}


struct MockApiTransport {
    handler: Box<
        dyn Fn(qqmusic_api::TransportRequest) -> qqmusic_api::Result<qqmusic_api::TransportResponse>
            + Send
            + Sync,
    >,
}

impl MockApiTransport {
    fn new<F>(f: F) -> std::sync::Arc<Self>
    where
        F: Fn(qqmusic_api::TransportRequest) -> qqmusic_api::Result<qqmusic_api::TransportResponse>
            + Send
            + Sync
            + 'static,
    {
        std::sync::Arc::new(Self {
            handler: Box::new(f),
        })
    }
}

impl qqmusic_api::ApiTransport for MockApiTransport {
    fn execute<'life0, 'async_trait>(
        &'life0 self,
        request: qqmusic_api::TransportRequest,
    ) -> std::pin::Pin<
        Box<
            dyn std::future::Future<Output = qqmusic_api::Result<qqmusic_api::TransportResponse>>
                + Send
                + 'async_trait,
        >,
    >
    where
        'life0: 'async_trait,
        Self: 'async_trait,
    {
        // Platform::Android 会先调用 music.getSession.session.GetSession 申请临时 session，
        // 本地桩在业务请求前自动应答该握手请求，网络错误用例除外（由调用方决定是否拦截）。
        if let qqmusic_api::HttpBody::Json(ref body) = request.body
            && body["req_0"]["module"] == "music.getSession.session"
            && body["req_0"]["method"] == "GetSession"
        {
            let resp = mock_json_response(
                &request.url,
                serde_json::json!({
                    "code": 0,
                    "req_0": {
                        "code": 0,
                        "data": { "session": { "uid": "synthetic-uid", "sid": "synthetic-sid" } }
                    }
                }),
            );
            return Box::pin(async move { Ok(resp) });
        }
        let res = (self.handler)(request);
        Box::pin(async move { res })
    }
}

fn mock_json_response(url: &str, body: serde_json::Value) -> qqmusic_api::TransportResponse {
    qqmusic_api::TransportResponse {
        status: 200,
        final_url: url.to_owned(),
        headers: vec![("content-type".to_owned(), "application/json".to_owned())],
        body: serde_json::to_vec(&body).unwrap(),
    }
}

fn synthetic_valid_qq_cred_json() -> String {
    serde_json::json!({
        "musicid": 987654,
        "str_musicid": "987654",
        "encrypt_uin": "SYNTHETIC_EUIN",
        "musickey": "SYNTHETIC_MKEY_OLD",
        "refresh_key": "SYNTHETIC_RKEY_OLD",
        "refresh_token": "SYNTHETIC_RTOK_OLD",
        "access_token": "SYNTHETIC_ATOK_OLD",
        "openid": "SYNTHETIC_OPENID",
        "musickey_create_time": 1700000000,
        "key_expires_in": 259200,
        "expired_at": 1700259200,
        "login_type": 2
    })
    .to_string()
}

#[test]
fn login_refresh_rejects_malformed_and_incomplete_credentials_via_jni() {
    let _guard = GLOBAL_ERROR_TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let _guard = TEST_VM.attach_current_thread().unwrap();
    let current = || TEST_VM.get_env().unwrap();
    let mut env = current();

    // 1. 空串 / 非法 JSON（不得回显任何敏感片段）
    for bad in ["", "   ", r#"{"musickey":"TOP_SECRET_MUST_NOT_ECHO""#] {
        let raw = login_refresh(current(), JObject::null(), new_jstring(&mut env, bad));
        assert!(read_returned_jstring(&mut env, raw).is_empty());
        let err_json =
            read_returned_jstring(&mut env, login_last_error(current(), JObject::null(), 0));
        let payload: LoginErrorPayload = serde_json::from_str(&err_json).unwrap();
        assert_eq!(payload.category, "protocol");
        assert_eq!(payload.code, Some(STATUS_PROTOCOL));
        assert!(payload.reason.is_none(), "wired entry must not report not_wired");
        assert!(!payload.message.contains("TOP_SECRET_MUST_NOT_ECHO"));
        assert!(read_returned_jstring(&mut env, login_last_error(current(), JObject::null(), 0)).is_empty());
    }

    // 2. 关键字段缺失（不发网即拦截）：缺 musickey / 缺 openid / 缺 refresh_token / 缺 refresh_key / 微信缺 unionid
    let incomplete_cases = [
        serde_json::json!({"musicid": 100, "openid": "o", "refresh_token": "rt", "refresh_key": "rk", "login_type": 2}),
        serde_json::json!({"musicid": 100, "musickey": "mk", "refresh_token": "rt", "refresh_key": "rk", "login_type": 2}),
        serde_json::json!({"musicid": 100, "musickey": "mk", "openid": "o", "refresh_key": "rk", "login_type": 2}),
        serde_json::json!({"musicid": 100, "musickey": "mk", "openid": "o", "refresh_token": "rt", "login_type": 2}),
        serde_json::json!({"musicid": 100, "musickey": "mk", "openid": "o", "refresh_token": "rt", "refresh_key": "rk", "login_type": 1}),
    ];
    for case in incomplete_cases {
        let raw = login_refresh(
            current(),
            JObject::null(),
            new_jstring(&mut env, &case.to_string()),
        );
        assert!(read_returned_jstring(&mut env, raw).is_empty());
        let err_json =
            read_returned_jstring(&mut env, login_last_error(current(), JObject::null(), 0));
        let payload: LoginErrorPayload = serde_json::from_str(&err_json).unwrap();
        assert_eq!(payload.category, "protocol");
        assert_eq!(payload.code, Some(STATUS_PROTOCOL));
        assert!(payload.message.contains("missing required"));
    }
}

#[test]
fn login_check_expired_rejects_malformed_and_incomplete_credentials_via_jni() {
    let _guard = GLOBAL_ERROR_TEST_LOCK.lock().unwrap_or_else(|e| e.into_inner());
    let _guard = TEST_VM.attach_current_thread().unwrap();
    let current = || TEST_VM.get_env().unwrap();
    let mut env = current();

    for bad in ["", "not-json", r#"{"musicid":0,"musickey":"mk"}"#, r#"{"musicid":100}"#] {
        let status = login_check_expired(current(), JObject::null(), new_jstring(&mut env, bad));
        assert_eq!(status, STATUS_PROTOCOL);
        let err_json =
            read_returned_jstring(&mut env, login_last_error(current(), JObject::null(), 0));
        let payload: LoginErrorPayload = serde_json::from_str(&err_json).unwrap();
        assert_eq!(payload.category, "protocol");
        assert_eq!(payload.code, Some(STATUS_PROTOCOL));
        assert!(payload.reason.is_none());
        assert!(read_returned_jstring(&mut env, login_last_error(current(), JObject::null(), 0)).is_empty());
    }
}

#[test]
fn login_refresh_with_mock_transport_succeeds_and_maps_errors() {
    let rt = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .unwrap();
    let input = synthetic_valid_qq_cred_json();

    // 1. 刷新成功：核对请求含 loginMode=2、tmeLoginType=2、expired_in=expired_at，并返回新 Credential wire JSON
    let captured_req = std::sync::Arc::new(std::sync::Mutex::new(None::<serde_json::Value>));
    let captured_clone = captured_req.clone();
    let ok_transport = MockApiTransport::new(move |req| {
        if let qqmusic_api::HttpBody::Json(body) = &req.body {
            *captured_clone.lock().unwrap() = Some(body.clone());
        }
        Ok(mock_json_response(
            &req.url,
            serde_json::json!({
                "code": 0,
                "req_0": {
                    "code": 0,
                    "data": {
                        "musicid": 987654,
                        "str_musicid": "987654",
                        "encryptUin": "SYNTHETIC_EUIN_NEW",
                        "musickey": "SYNTHETIC_MKEY_NEW",
                        "refresh_key": "SYNTHETIC_RKEY_NEW",
                        "refresh_token": "SYNTHETIC_RTOK_NEW",
                        "access_token": "SYNTHETIC_ATOK_NEW",
                        "openid": "SYNTHETIC_OPENID",
                        "musickeyCreateTime": 1700250000,
                        "keyExpiresIn": 259200,
                        "expired_at": 1700509200,
                        "loginType": 2
                    }
                }
            }),
        ))
    });
    let ok_client = qqmusic_api::Client::new_with_transport(
        None,
        Some(qqmusic_api::Platform::Android),
        ok_transport,
    );
    let refreshed_json = refresh_credential_with_client(&rt, &ok_client, &input).unwrap();
    let refreshed: Credential = serde_json::from_str(&refreshed_json).unwrap();
    assert_eq!(refreshed.musicid, 987654);
    assert_eq!(refreshed.musickey, "SYNTHETIC_MKEY_NEW");
    assert_eq!(refreshed.refresh_key, "SYNTHETIC_RKEY_NEW");
    assert_eq!(refreshed.musickey_create_time, 1700250000);
    assert_eq!(refreshed.key_expires_in, 259200);
    assert_eq!(refreshed.login_type, 2);

    let sent_body = captured_req.lock().unwrap().clone().unwrap();
    assert_eq!(sent_body["comm"]["tmeLoginType"], 2);
    assert_eq!(sent_body["req_0"]["module"], "music.login.LoginServer");
    assert_eq!(sent_body["req_0"]["method"], "Login");
    assert_eq!(sent_body["req_0"]["param"]["loginMode"], 2);
    assert_eq!(sent_body["req_0"]["param"]["expired_in"], 1700259200);

    // 2. 服务端返回 1000 / 104401 / 104400 -> 映射为 STATUS_CREDENTIAL_EXPIRED (-11)
    for exp_code in [1000_i64, 104401, 104400] {
        let transport = MockApiTransport::new(move |req| {
            Ok(mock_json_response(
                &req.url,
                serde_json::json!({
                    "code": 0,
                    "req_0": { "code": exp_code, "data": { "musickey": "RAW_BODY_SECRET" } }
                }),
            ))
        });
        let client = qqmusic_api::Client::new_with_transport(
            None,
            Some(qqmusic_api::Platform::Android),
            transport,
        );
        let (status, payload) = refresh_credential_with_client(&rt, &client, &input).unwrap_err();
        assert_eq!(status, STATUS_CREDENTIAL_EXPIRED);
        assert_eq!(payload.category, "credential_expired");
        assert!(!payload.message.contains("RAW_BODY_SECRET"));
    }

    // 3. 服务端返回其他登录业务错（如 20277）-> LoginApi 转 QmError::CredentialRefresh -> -12
    let refresh_err_transport = MockApiTransport::new(move |req| {
        Ok(mock_json_response(
            &req.url,
            serde_json::json!({
                "code": 0,
                "req_0": { "code": 20277, "data": { "musickey": "RAW_BODY_SECRET" } }
            }),
        ))
    });
    let refresh_err_client = qqmusic_api::Client::new_with_transport(
        None,
        Some(qqmusic_api::Platform::Android),
        refresh_err_transport,
    );
    let (status, payload) =
        refresh_credential_with_client(&rt, &refresh_err_client, &input).unwrap_err();
    assert_eq!(status, STATUS_CREDENTIAL_REFRESH);
    assert_eq!(payload.category, "credential_refresh");
    assert!(!payload.message.contains("RAW_BODY_SECRET"));

    // 4. 传输层网络超时 -> STATUS_NETWORK (-10) 且 retryable=true
    let net_transport = MockApiTransport::new(move |_req| {
        Err(QmError::Network(qqmusic_api::NetworkError {
            kind: qqmusic_api::NetworkErrorKind::Timeout,
            message: "synthetic timeout".into(),
        }))
    });
    let net_client = qqmusic_api::Client::new_with_transport(
        None,
        Some(qqmusic_api::Platform::Android),
        net_transport,
    );
    let (status, payload) = refresh_credential_with_client(&rt, &net_client, &input).unwrap_err();
    assert_eq!(status, STATUS_NETWORK);
    assert_eq!(payload.category, "network");
    assert!(payload.retryable);
}

#[test]
fn login_check_expired_with_mock_transport_returns_alive_expired_and_maps_errors() {
    let rt = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .unwrap();
    let input = synthetic_valid_qq_cred_json();

    // 1. code=0 -> LOGIN_OK (0) 存活
    let alive_transport = MockApiTransport::new(move |req| {
        Ok(mock_json_response(
            &req.url,
            serde_json::json!({
                "code": 0,
                "req_0": { "code": 0, "data": {} }
            }),
        ))
    });
    let alive_client = qqmusic_api::Client::new_with_transport(
        None,
        Some(qqmusic_api::Platform::Android),
        alive_transport,
    );
    assert_eq!(
        check_expired_with_client(&rt, &alive_client, &input).unwrap(),
        LOGIN_OK
    );

    // 2. code=1000/104401/104400 -> LOGIN_CHECK_EXPIRED (1) 已过期
    for exp_code in [1000_i64, 104401, 104400] {
        let transport = MockApiTransport::new(move |req| {
            Ok(mock_json_response(
                &req.url,
                serde_json::json!({
                    "code": 0,
                    "req_0": { "code": exp_code, "data": {} }
                }),
            ))
        });
        let client = qqmusic_api::Client::new_with_transport(
            None,
            Some(qqmusic_api::Platform::Android),
            transport,
        );
        assert_eq!(
            check_expired_with_client(&rt, &client, &input).unwrap(),
            LOGIN_CHECK_EXPIRED
        );
    }

    // 3. 未知非过期业务码（如 10007）-> 负状态码 (-13)，不误判为过期
    let other_transport = MockApiTransport::new(move |req| {
        Ok(mock_json_response(
            &req.url,
            serde_json::json!({
                "code": 0,
                "req_0": { "code": 10007, "data": { "musickey": "RAW_BODY_SECRET" } }
            }),
        ))
    });
    let other_client = qqmusic_api::Client::new_with_transport(
        None,
        Some(qqmusic_api::Platform::Android),
        other_transport,
    );
    let (status, payload) = check_expired_with_client(&rt, &other_client, &input).unwrap_err();
    assert_eq!(status, STATUS_LOGIN_BUSINESS);
    assert_eq!(payload.category, "login_business");
    assert_eq!(payload.code, Some(10007));
    assert!(!payload.message.contains("RAW_BODY_SECRET"));

    // 4. 网络错误 -> STATUS_NETWORK (-10)
    let net_transport = MockApiTransport::new(move |_req| {
        Err(QmError::Network(qqmusic_api::NetworkError {
            kind: qqmusic_api::NetworkErrorKind::Connect,
            message: "synthetic connect failure".into(),
        }))
    });
    let net_client = qqmusic_api::Client::new_with_transport(
        None,
        Some(qqmusic_api::Platform::Android),
        net_transport,
    );
    let (status, payload) = check_expired_with_client(&rt, &net_client, &input).unwrap_err();
    assert_eq!(status, STATUS_NETWORK);
    assert_eq!(payload.category, "network");
}

fn mobile_fixture(env: &mut JNIEnv<'_>) -> i64 {
    let current = || TEST_VM.get_env().unwrap();
    let id = login_attempt_create(current(), JObject::null());
    let transport = MockApiTransport::new(|req| {
        let qqmusic_api::HttpBody::Json(body) = &req.body else { panic!() };
        assert_eq!(body["req_0"]["method"], "CreateQRCode");
        assert_eq!(body["req_0"]["param"]["ct"], 19);
        assert_eq!(body["req_0"]["param"]["cv"], 2201);
        assert_eq!(body["comm"]["ct"], 23);
        assert_eq!(body["comm"]["cv"], 0);
        assert_eq!(body["comm"]["platform"], "yqq");
        assert!(body["comm"].get("QIMEI36").is_none());
        Ok(mock_json_response(&req.url, serde_json::json!({
            "code": 0, "req_0": {"code": 0, "data": {
                "qrcodeID": "synthetic", "qrcode": "data:image/png;base64,iVBORw0KGgo="
            }}
        })))
    });
    lookup_attempt(id).unwrap().lock().unwrap().as_mut().unwrap().client =
        qqmusic_api::Client::new_with_transport(None, Some(qqmusic_api::Platform::Android), transport);
    let raw = login_mobile_qr_create(current(), JObject::null(), id);
    let json: serde_json::Value = serde_json::from_str(&read_returned_jstring(env, raw)).unwrap();
    assert_eq!(json, serde_json::json!({
        "qrcodeId": "synthetic", "imagePngBase64": "iVBORw0KGgo=", "mime": "image/png"
    }));
    id
}

#[test]
fn music_app_qr_keeps_pc_type_until_observed_exchange() {
    let mut env = TEST_VM.attach_current_thread().unwrap();
    let id = mobile_fixture(&mut env);
    let result = super::login::mobile_run(id, 180_000, |_, qr, _, _| async move {
        assert!(matches!(qr.qr_type, qqmusic_api::models::login::QRLoginType::Pc));
        Ok(mobile_success())
    });
    assert_eq!(result, Ok(LOGIN_OK));
    assert_eq!(login_attempt_destroy(TEST_VM.get_env().unwrap(), JObject::null(), id), LOGIN_OK);
}

fn mobile_success() -> Vec<qqmusic_api::models::login::QRLoginResult> {
    use qqmusic_api::models::login::{QRCodeLoginEvents, QRLoginResult};
    vec![QRLoginResult {
        event: QRCodeLoginEvents::Done,
        credential: Some(serde_json::from_str(&synthetic_valid_qq_cred_json()).unwrap()),
    }]
}

#[test]
fn mobile_create_and_run_publish_one_complete_credential() {
    use MobileLoginEvent::*;
    let mut env = TEST_VM.attach_current_thread().unwrap();
    let id = mobile_fixture(&mut env);
    let result = super::login::mobile_run(id, 180_000, |_, qr, timeout, observe| async move {
        assert_eq!(qr.identifier, "synthetic");
        assert_eq!(timeout.as_secs(), 180);
        for progress in [Connected, Subscribed, Scanned, CredentialsParsed, Exchanging, Exchanged] {
            observe(progress);
        }
        Ok(mobile_success())
    });
    assert_eq!(result, Ok(LOGIN_OK));
    let current = || TEST_VM.get_env().unwrap();
    let raw = login_poll_events(current(), JObject::null(), id);
    let events: Vec<serde_json::Value> =
        serde_json::from_str(&read_returned_jstring(&mut env, raw)).unwrap();
    assert_eq!(
        events.iter().map(|event| event["type"].as_str().unwrap()).collect::<Vec<_>>(),
        ["connected", "subscribed", "scanned", "exchanging", "exchanged"]
    );
    assert_eq!(events[4]["credential"], serde_json::to_value(mobile_success()[0].credential.as_ref().unwrap()).unwrap());
    assert_eq!(login_attempt_destroy(current(), JObject::null(), id), LOGIN_OK);
}

#[test]
fn mobile_run_maps_terminal_events_and_errors() {
    use qqmusic_api::models::login::{QRCodeLoginEvents, QRLoginResult};
    let mut env = TEST_VM.attach_current_thread().unwrap();
    let current = || TEST_VM.get_env().unwrap();
    let terminal = |event| Ok(vec![QRLoginResult { event, credential: None }]);
    for (response, kind, status, code) in [
        (terminal(QRCodeLoginEvents::Refuse), "refused", STATUS_QR_FLOW, None),
        (terminal(QRCodeLoginEvents::Timeout), "expired", STATUS_QR_FLOW, None),
        (terminal(QRCodeLoginEvents::Done), "failed", STATUS_QR_FLOW, Some(STATUS_QR_FLOW)),
        (Err(QmError::Login { code: 20279, message: "synthetic".into() }), "failed", STATUS_LOGIN_BUSINESS, Some(20279)),
        (Err(QmError::Http { status: 503, body: "synthetic".into() }), "failed", STATUS_NETWORK, Some(503)),
    ] {
        let id = mobile_fixture(&mut env);
        assert_eq!(
            super::login::mobile_run(id, 500, |_, _, _, _| async move { response }),
            Err(status)
        );
        let raw = login_poll_events(current(), JObject::null(), id);
        let events: Vec<LoginEvent> = serde_json::from_str(&read_returned_jstring(&mut env, raw)).unwrap();
        assert_eq!(events.len(), 1);
        assert_eq!(events[0].kind, kind);
        assert_eq!(events[0].code, code);
        assert!(events[0].credential.is_none());
        let payload = super::login::take_error(id).unwrap();
        assert!(!payload.message.contains("synthetic"));
        assert!(super::login::take_error(id).is_none());
        login_attempt_destroy(current(), JObject::null(), id);
    }
}

#[test]
fn mobile_inflight_cancel_and_destroy_reject_late_success() {
    use std::sync::mpsc;
    use std::time::Duration;
    let mut env = TEST_VM.attach_current_thread().unwrap();
    let current = || TEST_VM.get_env().unwrap();
    for destroy in [false, true] {
        let id = mobile_fixture(&mut env);
        let (entered, ready) = mpsc::channel();
        let (release, wait) = mpsc::channel();
        let worker = std::thread::spawn(move || {
            super::login::mobile_run(id, 500, |_, _, _, observe| async move {
                observe(MobileLoginEvent::Exchanging);
                entered.send(()).unwrap();
                // 故意不让出当前 poll，模拟 abort 与最后一次就绪同时发生。
                wait.recv_timeout(Duration::from_secs(5)).unwrap();
                observe(MobileLoginEvent::Scanned);
                observe(MobileLoginEvent::Exchanged);
                Ok(mobile_success())
            })
        });
        ready.recv_timeout(Duration::from_secs(5)).unwrap();
        if destroy {
            assert_eq!(login_attempt_destroy(current(), JObject::null(), id), LOGIN_OK);
            assert!(lookup_attempt(id).is_none());
        } else {
            assert_eq!(login_attempt_cancel(current(), JObject::null(), id), LOGIN_OK);
        }
        release.send(()).unwrap();
        assert_eq!(worker.join().unwrap(), Err(STATUS_CANCELLED));
        let raw = login_poll_events(current(), JObject::null(), id);
        assert_eq!(read_returned_jstring(&mut env, raw), "[]");
        login_attempt_destroy(current(), JObject::null(), id);
    }
}

#[test]
fn mobile_cancel_drops_pending_future() {
    use std::sync::mpsc;
    use std::time::Duration;
    let mut env = TEST_VM.attach_current_thread().unwrap();
    let current = || TEST_VM.get_env().unwrap();
    let id = mobile_fixture(&mut env);
    let (entered, ready) = mpsc::channel();
    let (done, result) = mpsc::channel();
    let worker = std::thread::spawn(move || {
        let status = super::login::mobile_run(id, 500, |_, _, _, _| async move {
            entered.send(()).unwrap();
            std::future::pending().await
        });
        done.send(status).unwrap();
    });
    ready.recv_timeout(Duration::from_secs(5)).unwrap();
    login_attempt_cancel(current(), JObject::null(), id);
    assert_eq!(result.recv_timeout(Duration::from_secs(5)).unwrap(), Err(STATUS_CANCELLED));
    worker.join().unwrap();
    login_attempt_destroy(current(), JObject::null(), id);
}

#[test]
fn mobile_create_network_failure_is_scoped_and_redacted() {
    let mut env = TEST_VM.attach_current_thread().unwrap();
    let current = || TEST_VM.get_env().unwrap();
    let id = login_attempt_create(current(), JObject::null());
    let transport = MockApiTransport::new(|_| {
        Err(QmError::Network(qqmusic_api::NetworkError {
            kind: qqmusic_api::NetworkErrorKind::Connect,
            message: "fixture-private".into(),
        }))
    });
    lookup_attempt(id).unwrap().lock().unwrap().as_mut().unwrap().client =
        qqmusic_api::Client::new_with_transport(None, Some(qqmusic_api::Platform::Android), transport);
    let raw = login_mobile_qr_create(current(), JObject::null(), id);
    assert!(read_returned_jstring(&mut env, raw).is_empty());
    let error = super::login::take_error(id).unwrap();
    assert_eq!(error.code, Some(STATUS_NETWORK));
    assert!(!error.message.contains("fixture-private"));
    assert!(super::login::take_error(id).is_none());
    login_attempt_destroy(current(), JObject::null(), id);
}

#[test]
fn mobile_exchange_preserves_observed_and_direct_codes_in_event_and_error_slot() {
    let mut env = TEST_VM.attach_current_thread().unwrap();
    for (observed, error, status, code) in [
        (Some(20261), QmError::Login { code: 20261, message: "synthetic".into() }, STATUS_LOGIN_BUSINESS, 20261),
        (None, QmError::GlobalApi { code: -1, data: "synthetic".into() }, STATUS_PROTOCOL, -1),
    ] {
        let id = mobile_fixture(&mut env);
        let result = super::login::mobile_run(id, 1000, |_, _, _, observe| async move {
            observe(MobileLoginEvent::Scanned);
            observe(MobileLoginEvent::Exchanging);
            if observed.is_some() {
                observe(MobileLoginEvent::Failure { code: observed });
            }
            Err(error)
        });
        assert_eq!(result, Err(status));
        let raw = login_poll_events(TEST_VM.get_env().unwrap(), JObject::null(), id);
        let events: Vec<LoginEvent> = serde_json::from_str(&read_returned_jstring(&mut env, raw)).unwrap();
        assert_eq!(events.iter().map(|e| e.kind.as_str()).collect::<Vec<_>>(), ["scanned", "exchanging", "failed"]);
        assert_eq!(events[2].code, Some(code));
        assert!(events.iter().all(|e| e.credential.is_none()));
        let payload = super::login::take_error(id).unwrap();
        assert_eq!(payload.code, Some(code));
        assert_eq!(payload.message, "移动扫码失败");
        assert!(!payload.retryable);
        login_attempt_destroy(TEST_VM.get_env().unwrap(), JObject::null(), id);
    }
}

#[test]
fn mobile_never_replays_a_dropped_exchange() {
    let mut env = TEST_VM.attach_current_thread().unwrap();
    let current = || TEST_VM.get_env().unwrap();
    let id = mobile_fixture(&mut env);
    let result = super::login::mobile_run(id, 1000, |_, _, _, observe| async move {
        observe(MobileLoginEvent::Exchanging);
        Err(QmError::Network(qqmusic_api::NetworkError {
            kind: qqmusic_api::NetworkErrorKind::Timeout,
            message: "timeout".into(),
        }))
    });
    assert_eq!(result, Err(STATUS_NETWORK));
    assert!(!super::login::take_error(id).unwrap().retryable);
    assert_eq!(login_mobile_qr_run(current(), JObject::null(), id, 1000), STATUS_PROTOCOL);
    login_attempt_destroy(current(), JObject::null(), id);
}

fn attempt_fixture(transport: std::sync::Arc<MockApiTransport>) -> i64 {
    let id = login_attempt_create(TEST_VM.get_env().unwrap(), JObject::null());
    lookup_attempt(id).unwrap().lock().unwrap().as_mut().unwrap().client =
        qqmusic_api::Client::new_with_transport(None, Some(qqmusic_api::Platform::Android), transport);
    id
}

fn exchange_via_jni(id: i64, code: &str, cookies: &str, now: i64) -> String {
    let mut env = TEST_VM.get_env().unwrap();
    let raw = login_oauth_exchange(
        TEST_VM.get_env().unwrap(),
        JObject::null(),
        id,
        new_jstring(&mut env, code),
        new_jstring(&mut env, cookies),
        now,
    );
    read_returned_jstring(&mut env, raw)
}

#[test]
fn oauth_invalid_inputs_are_local_and_redacted() {
    use std::sync::{Arc, atomic::{AtomicUsize, Ordering}};
    let _env = TEST_VM.attach_current_thread().unwrap();
    let count = Arc::new(AtomicUsize::new(0));
    let calls = count.clone();
    let id = attempt_fixture(MockApiTransport::new(move |_| {
        calls.fetch_add(1, Ordering::SeqCst);
        Err(QmError::Other("不应发网".into()))
    }));
    for (code, cookies, now) in [
        ("", "fixture=v", 0), ("fixture", "", 0), (" ", "fixture=v", 0),
        ("fixture", "  ", 0), ("fixture", "k=v", -1), ("fixture", "k=v;k=z", 0),
        ("fixture", "; ;", 0), ("fixture", "k=; z= ", 0),
    ] {
        assert!(exchange_via_jni(id, code, cookies, now).is_empty());
        let error = super::login::take_error(id).unwrap();
        assert_eq!(error.code, Some(STATUS_PROTOCOL));
        assert!(!error.message.contains("fixture"));
        assert!(super::login::take_error(id).is_none());
    }
    assert_eq!(count.load(Ordering::SeqCst), 0);
    login_attempt_destroy(TEST_VM.get_env().unwrap(), JObject::null(), id);
}

#[test]
fn oauth_exchange_preserves_wire_and_epoch_units() {
    let _env = TEST_VM.attach_current_thread().unwrap();
    let now = 1_700_000_000_123;
    for (created, expiry) in [
        (0_i64, now + 86_400_000),
        (1_700_000_000, 1_700_003_600_000),
        (now, now + 3_600_000),
    ] {
        let id = attempt_fixture(MockApiTransport::new(move |req| {
            let qqmusic_api::HttpBody::Json(body) = req.body else { panic!() };
            assert_eq!(body["req"]["method"], "QQLogin");
            assert_eq!(body["req"]["param"]["code"], "fixture+code");
            assert_eq!(body["comm"]["tmeLoginType"], 2);
            assert!(body["comm"].get("g_tk").is_none());
            assert!(req.headers.iter().any(|(k, v)| k.eq_ignore_ascii_case("cookie") && v == "fixture=v"));
            Ok(mock_json_response(&req.url, serde_json::json!({
                "code":0,"req":{"code":0,"data":{
                    "musicid":7,"musickey":"synthetic","musickeyCreateTime":created,"keyExpiresIn":3600
                }}
            })))
        }));
        let raw = exchange_via_jni(id, "fixture+code", "fixture=v", now);
        let reply: serde_json::Value = serde_json::from_str(&raw).unwrap();
        assert_eq!(reply["expiresAtMs"], expiry);
        assert_eq!(reply["credential"]["expired_at"], expiry / 1000);
        assert_eq!(reply["credential"]["login_type"], 2);
        assert_eq!(reply["credential"]["str_musicid"], "7");
        assert!(reply["cookieHeader"].as_str().unwrap().contains("qqmusic_uin=7"));
        assert!(super::login::take_error(id).is_none());
        login_attempt_destroy(TEST_VM.get_env().unwrap(), JObject::null(), id);
    }
}

#[test]
fn oauth_identity_conflict_business_and_typed_errors_stay_scoped() {
    let _env = TEST_VM.attach_current_thread().unwrap();
    for (case, expected) in [(0, STATUS_PROTOCOL), (1, STATUS_PROTOCOL), (2, STATUS_CREDENTIAL_EXPIRED), (3, STATUS_NETWORK)] {
        let id = attempt_fixture(MockApiTransport::new(move |req| match case {
            0 => Ok(mock_json_response(&req.url, serde_json::json!({
                "code":0,"req":{"code":0,"data":{"musicid":7,"str_musicid":"8","musickey":"synthetic"}}
            }))),
            1 => Ok(mock_json_response(&req.url, serde_json::json!({"code":0,"req":{"code":104401}}))),
            2 => Err(QmError::CredentialExpired("synthetic".into())),
            _ => Err(QmError::Io("synthetic".into())),
        }));
        assert!(exchange_via_jni(id, "fixture", "k=v", 0).is_empty());
        let error = super::login::take_error(id).unwrap();
        assert_eq!(error.code, Some(expected));
        assert_eq!(error.message, "授权换票失败");
        assert!(!error.retryable);
        login_attempt_destroy(TEST_VM.get_env().unwrap(), JObject::null(), id);
    }
}

#[test]
fn oauth_inflight_cancel_and_destroy_discard_late_credential() {
    use std::sync::{Mutex, mpsc};
    use std::time::Duration;
    let _env = TEST_VM.attach_current_thread().unwrap();
    let current = || TEST_VM.get_env().unwrap();
    for destroy in [false, true] {
        let (entered, ready) = mpsc::channel();
        let (release, wait) = mpsc::channel();
        let wait = Mutex::new(wait);
        let id = attempt_fixture(MockApiTransport::new(move |req| {
            entered.send(req.cancellation.clone()).unwrap();
            wait.lock().unwrap().recv_timeout(Duration::from_secs(5)).unwrap();
            Ok(mock_json_response(&req.url, serde_json::json!({
                "code":0,"req":{"code":0,"data":{"musicid":7,"musickey":"synthetic"}}
            })))
        }));
        let worker = std::thread::spawn(move || {
            let _env = TEST_VM.attach_current_thread().unwrap();
            exchange_via_jni(id, "fixture", "k=v", 0)
        });
        let token = ready.recv_timeout(Duration::from_secs(5)).unwrap();
        assert!(!token.is_cancelled());
        if destroy {
            login_attempt_destroy(current(), JObject::null(), id);
            assert!(lookup_attempt(id).is_none());
        } else {
            assert_eq!(login_attempt_cancel(current(), JObject::null(), id), LOGIN_OK);
        }
        assert!(token.is_cancelled());
        release.send(()).unwrap();
        assert!(worker.join().unwrap().is_empty());
        if !destroy {
            assert_eq!(super::login::take_error(id).unwrap().code, Some(STATUS_CANCELLED));
            login_attempt_destroy(current(), JObject::null(), id);
        }
    }
}

fn desktop_fixture(statuses: &[&str], exchange: impl Fn(&qqmusic_api::TransportRequest) + Send + Sync + 'static) -> i64 {
    let steps = std::sync::Mutex::new(statuses.iter().map(|s| s.to_string()).collect::<std::collections::VecDeque<_>>());
    attempt_fixture(MockApiTransport::new(move |req| {
        let mut reply = qqmusic_api::TransportResponse {
            status: 200,
            final_url: req.url.clone(),
            headers: vec![],
            body: vec![],
        };
        if req.url.contains("/ptqrshow") {
            reply.headers.push(("Set-Cookie".into(), "qrsig=synthetic-marker; Path=/".into()));
            reply.body = b"\x89PNG\r\n\x1a\n".to_vec();
        } else if req.url.contains("/ptqrlogin") {
            assert!(req.headers.iter().any(|(k, v)| k.eq_ignore_ascii_case("cookie") && v == "qrsig=synthetic-marker"));
            let status = steps.lock().unwrap().pop_front().unwrap();
            reply.body = format!("ptuiCB('{status}','0','https://ssl.ptlogin2.graph.qq.com/check_sig')").into_bytes();
        } else if req.url.contains("/check_sig") {
            reply.status = 302;
            reply.headers.push(("Location".into(), "https://graph.qq.com/oauth2.0/login_jump".into()));
            reply.headers.push(("Set-Cookie".into(), "p_skey=synthetic-only".into()));
        } else if req.url.contains("/oauth2.0/authorize") {
            reply.status = 302;
            reply.headers.push(("Location".into(), "https://y.qq.com/portal/wx_redirect.html?login_type=1&surl=https%3A%2F%2Fy.qq.com%2F&state=state&code=fixture".into()));
        } else {
            let qqmusic_api::HttpBody::Json(body) = &req.body else { panic!() };
            assert_eq!(body["req"]["method"], "QQLogin");
            assert_eq!(body["req"]["param"]["code"], "fixture");
            exchange(&req);
            let data: serde_json::Value = serde_json::from_str(&synthetic_valid_qq_cred_json()).unwrap();
            return Ok(mock_json_response(&req.url, serde_json::json!({"code":0,"req":{"code":0,"data":data}})));
        }
        Ok(reply)
    }))
}

fn desktop_call(id: i64, create: bool) -> String {
    let mut env = TEST_VM.get_env().unwrap();
    let call = if create { login_desktop_qr_create } else { login_desktop_qr_poll };
    let raw = call(TEST_VM.get_env().unwrap(), JObject::null(), id);
    read_returned_jstring(&mut env, raw)
}

#[test]
fn desktop_create_keeps_secret_until_destroy() {
    let _env = TEST_VM.attach_current_thread().unwrap();
    let id = desktop_fixture(&[], |_| panic!());
    let slot = lookup_attempt(id).unwrap();
    let text = desktop_call(id, true);
    assert!(!text.contains("qrsig") && !text.contains("synthetic-marker"));
    let image: serde_json::Value = serde_json::from_str(&text).unwrap();
    assert_eq!(image.as_object().unwrap().len(), 3);
    assert_eq!(image["imagePngBase64"], "iVBORw0KGgo=");
    assert_eq!(image["mime"], "image/png");
    assert!(image["expiresAtMs"].as_u64().unwrap() > 0);
    assert!(slot.lock().unwrap().as_ref().unwrap().qrsig.is_some());
    assert!(desktop_call(id, true).is_empty());
    login_attempt_destroy(TEST_VM.get_env().unwrap(), JObject::null(), id);
    assert!(slot.lock().unwrap().is_none());
    assert!(desktop_call(id, false).is_empty());
}

#[test]
fn desktop_poll_exchanges_and_delivers_native_credential_once() {
    let _env = TEST_VM.attach_current_thread().unwrap();
    let id = desktop_fixture(&["66", "67", "0"], |_| {});
    assert!(!desktop_call(id, true).is_empty());
    for expected in ["WaitingScan", "WaitingConfirm"] {
        assert_eq!(desktop_call(id, false), serde_json::json!({"status":expected}).to_string());
    }
    let result: serde_json::Value = serde_json::from_str(&desktop_call(id, false)).unwrap();
    let mut expected: serde_json::Value = serde_json::from_str(&synthetic_valid_qq_cred_json()).unwrap();
    for key in ["first_login", "bind_account_type", "need_refresh_key_in"] {
        expected[key] = 0.into();
    }
    assert_eq!(result, serde_json::json!({"status":"Confirmed","session":expected}));
    let slot = lookup_attempt(id).unwrap();
    assert!(slot.lock().unwrap().as_ref().unwrap().qrsig.is_none());
    assert!(slot.lock().unwrap().as_ref().unwrap().events.is_empty());
    assert!(desktop_call(id, false).is_empty());
    assert_eq!(super::login::take_error(id).unwrap().code, Some(STATUS_PROTOCOL));
    login_attempt_destroy(TEST_VM.get_env().unwrap(), JObject::null(), id);
}

#[test]
fn desktop_expired_and_rejected_consume_secret() {
    let _env = TEST_VM.attach_current_thread().unwrap();
    for (code, expected) in [("65", "Expired"), ("68", "Rejected")] {
        let id = desktop_fixture(&[code], |_| panic!());
        assert!(!desktop_call(id, true).is_empty());
        assert_eq!(desktop_call(id, false), serde_json::json!({"status":expected}).to_string());
        assert!(lookup_attempt(id).unwrap().lock().unwrap().as_ref().unwrap().qrsig.is_none());
        login_attempt_destroy(TEST_VM.get_env().unwrap(), JObject::null(), id);
    }
}

#[test]
fn desktop_cancel_discards_inflight_confirmation() {
    use std::sync::{Mutex, mpsc};
    use std::time::Duration;
    let _env = TEST_VM.attach_current_thread().unwrap();
    let (entered, ready) = mpsc::channel();
    let (release, wait) = mpsc::channel();
    let wait = Mutex::new(wait);
    let id = desktop_fixture(&["0"], move |req| {
        entered.send(req.cancellation.clone()).unwrap();
        wait.lock().unwrap().recv_timeout(Duration::from_secs(5)).unwrap();
    });
    assert!(!desktop_call(id, true).is_empty());
    let worker = std::thread::spawn(move || {
        let _env = TEST_VM.attach_current_thread().unwrap();
        desktop_call(id, false)
    });
    let token = ready.recv_timeout(Duration::from_secs(5)).unwrap();
    assert!(!token.is_cancelled());
    assert_eq!(login_attempt_cancel(TEST_VM.get_env().unwrap(), JObject::null(), id), LOGIN_OK);
    assert!(token.is_cancelled());
    assert!(lookup_attempt(id).unwrap().lock().unwrap().as_ref().unwrap().qrsig.is_none());
    release.send(()).unwrap();
    assert!(worker.join().unwrap().is_empty());
    assert_eq!(super::login::take_error(id).unwrap().code, Some(STATUS_CANCELLED));
    login_attempt_destroy(TEST_VM.get_env().unwrap(), JObject::null(), id);
}

#[test]
fn desktop_errors_are_scoped_and_redacted() {
    let _env = TEST_VM.attach_current_thread().unwrap();
    let id = attempt_fixture(MockApiTransport::new(|_| Err(QmError::Io("synthetic-marker".into()))));
    assert!(desktop_call(id, true).is_empty());
    let error = super::login::take_error(id).unwrap();
    assert_eq!(error.code, Some(STATUS_NETWORK));
    assert_eq!(error.message, "桌面扫码失败");
    login_attempt_destroy(TEST_VM.get_env().unwrap(), JObject::null(), id);
}

#[test]
fn logout_checks_business_result_and_redacts_errors() {
    let rt = tokio::runtime::Builder::new_current_thread().enable_all().build().unwrap();
    let cred = serde_json::from_str(&synthetic_valid_qq_cred_json()).unwrap();
    for code in [0, 20279, -1] {
        let transport = MockApiTransport::new(move |req| {
            let qqmusic_api::HttpBody::Json(body) = req.body else { panic!() };
            // Android Client 在业务请求前还会尝试申请设备标识。
            if req.url.ends_with("/tme/trpc/proxy") {
                return Ok(mock_json_response(&req.url, serde_json::json!({})));
            }
            assert_eq!(body["req_0"]["method"], "Logout");
            assert_eq!(body["req_0"]["module"], "music.login.LoginServer");
            if code == -1 {
                return Err(QmError::Io("synthetic-marker".into()));
            }
            Ok(mock_json_response(&req.url, serde_json::json!({
                "code":0,"req_0":{"code":code,"data":{"msg":"synthetic-marker"}}
            })))
        });
        let client = qqmusic_api::Client::new_with_transport(None, Some(qqmusic_api::Platform::Android), transport);
        let result = super::login::logout_with_client(&rt, &client, &cred);
        if code == 0 {
            assert_eq!(result.unwrap(), LOGIN_OK);
        } else {
            let (status, error) = result.unwrap_err();
            assert_eq!(status, if code == -1 { STATUS_NETWORK } else { STATUS_LOGIN_BUSINESS });
            assert_eq!(error.message, "服务端登出失败");
            assert!(!error.retryable);
        }
    }
}
