# 19 位 ID 边界审计

基线为本工作区的 210f924。按十进制有符号 Long 审计，上限为 9223372036854775807。以下是静态检查结论，新增合成测试待 GitHub Actions 执行。

|路径|结论|
|---|---|
|Session.musicid、Creator.musicid|已核，无窄化。必填 Long，str_musicid 仅为可选文本，没有用它替代缺失数值的逻辑。原始 Long 能表示负数和零，身份判定另行校验。|
|QrRequests、QrExchange.musicid、QrLoginMachine|已修复。原先 +7 和 07 进入交换时都会变成 7。现在要求输入与正 Long 的十进制表示完全一致，超限或非规范输入在交换前进入 Interrupted。交换后逐字匹配候选账号。|
|CandidateVerifier|已核，无问题。候选与证据账号精确相等，喜欢目录的正数创建者转十进制串匹配账号，私有目录的创建者若存在则直接比较 Long。|
|AccountCatalog|已核，无窄化。uin 是字符串，创建者存在时转十进制串比对，归属冲突为 NeedsReview。依赖账号侧提供已核验的 uin。|
|Lyrics.songId、LyricPayload.songID|已核，无窄化。请求 Long? 与 songMid 二选一，响应 Long 必填。DTO 不校验歌曲 ID 正负。|
|Directory、Song、Page、MusicuCatalog|已核，无窄化。目录、歌曲及 disstid 为 Long，dirid 为目录类型，喜欢列表使用 disstid=0。浏览键保留文本，歌单详情入口用 toLongOrNull 校验正数。|
|序列化与分类|IdBoundaryTest 覆盖 kotlinx.serialization 1.7.3 文本与 JSON 树路径，断言超限整数及带引号的超限数字抛 SerializationException。AccountCatalog.read 与公开目录 checked 将其映射为 SchemaChanged。登录会话和歌词尚无完整线上消费路径。|
|存储与键|已核，无窄化。AccountScope、Active、SealedRow 保留字符串账号，Sealing 以 writeUTF 写入关联数据。Playlist、Track 使用 Long，目录 UI 键拼接字符串。未发现相关 SQL 表或数值缓存键。|
