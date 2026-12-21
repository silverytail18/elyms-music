# E2 协议字段对照

仅核对本地源码，未登录、未请求服务端。表内“已核”指字段名有源码证据，未验证线上必填性、签名选择、返回类型兼容性及应用 my.elyms.music 回跳登记。只记录接口事实，未引入参考实现。

- Q 为 QQMusicApi/qqmusic_api/（GPL），Y 为 YAQMC/crates/yaqmc-provider-qqmusic/src/（GPL）。
- W 为 QMusicWatch/app/src/main/java/com/ronan/qmusicwatch/network/ApiClient.kt（Apache-2.0），K 为 qq-music-api-yakult/src/services/user/playlistTracks.ts（MIT）。
- CGI 均为 POST https://u.y.qq.com/cgi-bin/musicu.fcg 或签名分支 https://u.y.qq.com/cgi-bin/musics.fcg 。Q core/executor.py 已核单调用请求 comm、req_0.{module,method,param} 和响应 code、req_0.{code,data}。下表列 param 与 data，构造器不注入设备、签名或会话。
- D 表示目录 id（tid/dissid）、dirid（dirId）、title（dirName/dissname/name）、songnum（songNum/song_cnt），别名见 Q models/base.py。P 表示 disstid、dirid、song_begin（从零开始）、song_num、tag、userinfo、orderlist。T 表示 code、subcode、dirinfo（D、creator.musicid/nick）、songlist_size、songlist[].id/mid/title、total_song_num、hasmore，见 Q models/songlist.py、models/base.py。

|端点与方法|请求|响应|证据与许可见上|状态|
|---|---|---|---|---|
|GET graph.qq.com/oauth2.0/authorize → y.qq.com/portal/wx_redirect.html（HTTPS）|state、redirect_uri|login_type=1、surl、state、code|Y qqmusic/oauth.rs|已核 QQ 渠道回跳形状|
|QQConnectLogin.LoginServer / QQLogin|code，comm.tmeLoginType=2|musicid、str_musicid、musickey、openid、access_token、refresh_token、refresh_key、encryptUin、musickeyCreateTime、keyExpiresIn、loginType|Q modules/login.py、models/request.py，Y qmapi/credential.rs|已核|
|music.musicasset.PlaylistBaseRead / GetPlaylistByUin|uin 字符串|total、bFinish、v_playlist[]（D、uin）|Q modules/user.py、models/user.py，K、W|已核，DTO 采用布尔 bFinish，W 另容忍数字|
|music.srfDissInfo.DissInfo / CgiGetDiss（我喜欢）|P，disstid=0、dirid=201、enc_host_uin|T|Q modules/user.py，W|已核|
|music.srfDissInfo.DissInfo / CgiGetDiss（详情）|P、onlysonglist|T|Q modules/songlist.py，K、W|已核|
|music.vkey.GetEVkey / CgiGetEVkey 或 music.vkey.GetVkey / UrlGetVkey|uin、guid、ctx、filename[]、songmid[]、songtype[]|expiration、midurlinfo[].songmid/filename/result/purl/vkey/ekey|Q modules/song.py、models/song.py，Y qmapi/vkey.rs，W 旁证 UrlGetVkey|已核，按 filename 关联，F0M0 .mflac、M800 .mp3、C400 .m4a 表示请求档位|
|music.musichallSong.PlayLyricInfo / GetPlayLyricInfo|songId 或 songMid、type、qrc、trans、roma、lrc_t、qrc_t、trans_t、roma_t、needSingingAnnotations、crypt（可选整数，缺省省略，Q modules/lyric.py 显式传 1，2026-12-21 裁决 C-12 修订）|songID、lyric、trans、roma、lrc_t、qrc_t、trans_t、roma_t|Q modules/lyric.py、models/lyric.py，Y qmapi/lyric.rs，W|已核，qrc=0/1 请求逐行/逐字，均读 lyric，实际格式待内容核验|

未核实字段 1 项。取址的 sip 在所选 Q 响应模型中未确认，未纳入 DTO。禁止据 filename 推定实际音质。登录错误码依据 Q modules/login.py，地区与挑战由明确的外部信号传入。按项目 §7 保留播放 104003 和搜索 2001 的未知原因。

## T05 · QQ 音乐 App 扫码

采用 Q modules/login.py 的 MOBILE 分支。每次尝试只订阅一次，轮询读取该订阅事件，参见 Y qqmusic/auth.rs 的 MobileLoginEvent 与单 worker。Q 的 QQ 分支走 ptqrshow / ptqrlogin，W 同目录 ControlPlaneClient.kt 调自有中转轮询，两者均不混入本通道。下表 K2 指 yakult 的 src/services/auth/（MIT）。

|端点|请求|响应|证据|状态|
|---|---|---|---|---|
|上述 CGI music.login.LoginServer / CreateQRCode|comm.ct=23、cv=0，param.tmeAppID=qqmusic、ct、cv（版本配置）|qrcode（Base64 PNG，去可选前缀）、qrcodeID|Q _get_mobile_qr、modules/_base.py，K2 bootstrap.ts|已核|
|wss://mu.y.qq.com:443/ws/handshake，MQTT CONNECT / SUBSCRIBE|AUTH_METHOD=pass，用户属性 tmeAppID、business、hashTag、clientTag、userID，订阅 management.qrcode_login/{qrcodeID}，属性 authorization、pubsub|消息属性 type 为 scanned、canceled、timeout、loginFailed、cookies，最后一种 JSON 载荷 cookies.qqmusic_uin.value 与 cookies.qqmusic_key.value|Q checking_mobile_qrcode、_connect_mobile_mqtt、_handle_mobile_message，K2 mqtt.ts|已核|
|上述 CGI music.login.LoginServer / Login|comm.tmeLoginType=6，param.musicid、qrCodeID、token|沿用 T02 Session|Q _handle_mobile_message，K2 credentialWire.ts|已核|

T05 未核实 1 项，服务端挑战有效期字段未见明确依据，未写入 DTO。网关若有可信期限取与任务 120 秒上限的较早者，收到 timeout 立即过期。未验证线上签名、设备参数、连接或实登。
