// SPDX-License-Identifier: GPL-3.0-or-later

use super::{
    INVALID_INPUT, INVALID_SESSION, Java_my_elyms_music_rustbridge_NativeBindings_create as create,
    Java_my_elyms_music_rustbridge_NativeBindings_destroy as destroy,
    Java_my_elyms_music_rustbridge_NativeBindings_process as process, OK,
};
use jni::objects::{JByteArray, JObject};
use jni::{InitArgsBuilder, JNIVersion, JavaVM};

#[test]
fn synthetic_jni_round_trip() {
    let args = InitArgsBuilder::new()
        .version(JNIVersion::V8)
        .option("-Xcheck:jni")
        .build()
        .unwrap();
    let vm = JavaVM::new(args).unwrap();
    let env = vm.attach_current_thread().unwrap();
    let current = || vm.get_env().unwrap();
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
