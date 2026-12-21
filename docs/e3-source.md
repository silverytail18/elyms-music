# E3 匿名目录与取址核对

2026-12-21 UTC，韩国服务器。仅向 https://u.y.qq.com/cgi-bin/musicu.fcg POST，comm 为 ct 24、cv 0、format json，UA Mozilla/5.0，Referer https://y.qq.com/，无登录态或签名。以下 HTTP 均为 200，外层与调用 code 均为 0。无原始响应入库，夹具全部人工合成。样本只代表本次请求。

|端点|时刻与规模|字段、分页、错误及 T02 差异|
|---|---|---|
|music.playlist.PlaylistSquare / GetRecommendFeed|13:01:44.963、45.874，From 0/400，Size 3，回 3/2 条。13:03:51.597、51.959 和 13:07:52.203、52.591 另测 0/3|新增 List[].Playlist.basic 的 tid/title。FromLimit 两次为 400，HasMore 为 true/false，未证明总数或游标。后两组相邻页无重复，用实际条数递增。|
|music.srfDissInfo.DissInfo / CgiGetDiss|13:01:45.305、45.590，偏移 0/3，各 3，总数 526。13:03:52.316、13:07:52.944 另各请求 50 条筛样|T02 一致，code/subcode 0，songlist_size 3，hasmore 1，dirinfo.id/dirid/title、creator.musicid、songlist[].id/mid/title 存在。公开页可由他人创建，单独校验目录 ID。|
|music.search.SearchCgiService / DoSearchForQQMusicMobile|13:01:42.631–44.685，歌曲/歌手/专辑/歌单依次各两页，每页请求 3。13:03:53.331–54.199 四类首屏复核 data.code 0。13:07:50.983–51.913 加 searchid、grp、关闭高亮，各请求 10 条|新增 body.item_song/singer/item_album/item_songlist。关键词周杰伦，均未取得非空结果，meta.curpage 1/2、sum 0、nextpage -1。非空字段仅据 QQMusicApi models/search.py 与合成测试，不能据此认为曲库无匹配。|
|同模块 DoSearchForQQMusicDesktop|13:06:32.421–34.527，四类各两页，每页请求 3|data.code 0，body 各分类嵌套 list，均空，未作在线回退。|
|musichall.song_list_server / GetSingerSongList|13:03:54.470、55.276，begin 0/3，各请求 3 回 30，totalNum 1012。13:06:34.802、35.170 改 0/30，各回 30，无交集|新增 singerMid、songList[].songInfo，按实际行数推进。|
|music.musichallAlbum.AlbumSongList / GetAlbumSongList|13:03:54.900、55.614，begin 0/3，各 3，总数 10|新增 albumMid、totalNum、songList[].songInfo，按行推进。|
|music.pf_song_detail_svr / get_song_detail_yqq|13:06:35.585，1 首|song_id 与 track_info.id 一致。新增独立读取 type、file、pay、action，不扩充领域 Track。|

T02 经实测修订 Common 增加可选 format，匿名通道显式传 json。T06 的三项 CatalogPort 保留账号代次检查，公开浏览独立使用 BrowsePort。GetPlaylistByUin 与 dirid 201 仅经合成夹具覆盖，授权传输由账号层提供，待真实账号验证 bFinish、归属、分页、重启和切号。公开搜索非空、末页及地区/挑战失败码均待核。

## T09 · 仅验证 API

同日 UTC，music.vkey.GetVkey / UrlGetVkey，每次一个文件。13:14:36.679、37.033 再取推荐两页，13:14:37.403 再请求歌单首 50 条，13:14:37.864、38.551 分别按两首歌的数字 ID 复取详情。三轮为重复核对，不能计为六首独立曲目。

|样本及请求|三次时刻|观察与判断|
|---|---|---|
|pay_play 0，C400 标准|13:03:52.737、13:07:53.368、13:14:38.270|外层/调用/result 均 0，purl 与 vkey 非空，songmid、filename 与请求一致，路径以 C400 开头，未见 preview。整曲地址候选。|
|pay_play 1，RS02 官方试听|13:03:53.037、13:07:53.713、13:14:38.930|同样三层 0，purl 与 vkey 非空且关联匹配，路径以 RS02 开头，未见 preview。仅试听，元数据区间 45572–75751 ms。|

- 后两轮另核 retcode、subcode 均 0。T02 Files 与 Location 核心字段一致，补充读取 data.retcode 和 sip（六次均为空数组），expiration 为整数。敏感响应由 :source 直接解析，原 T02 Locations 仅保留作字段基线。空数组按 YAQMC qmapi/vkey.rs 的公开主机事实采用 https://isure.stream.qqmusic.qq.com/，未验证该主机可达性。未访问任何媒体、未记录完整地址或票据。
- 免费样本也有 size_try 和区间，不能据此判试听。按 RS02 或明确 preview 标记限制，缺有效区间则停。参考 yakult protocol/previewFile.ts、playbackHints.ts 的 RS02、action.switch 位 27 事实，后者按疑似下架保守拒绝。regionDenied 是测试用显式信号，未证实上游同名字段。HTTP 451 按区域限制停，未知 104003、空地址不重试、不推定付费。
- 匿名权益保守封顶标准，付费仅请求有有效区间的试听。SQ/HQ 文件名、缺档与 GetEVkey 仅合成测试，未拿免费曲摸底。实际权益、地区拒绝、非空 sip、加密授权、短链续期、K80 解码/定位/实播和试听终点均未验。此处只给出请求档位，不认定实际音质或完整播放。
