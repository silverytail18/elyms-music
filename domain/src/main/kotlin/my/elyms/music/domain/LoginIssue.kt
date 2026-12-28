package my.elyms.music.domain

/** 登录页只能接收这些固定提示，不携带上游消息或响应正文。 */
enum class LoginIssue(val message: String) {
    Network("网络连接失败，请检查网络后重试"),
    Expired("登录已过期，请重新登录"),
    RefreshFailed("登录状态刷新失败，请重新登录"),
    Restricted("账号受限，请在 QQ 音乐官方客户端查看账号状态"),
    DeviceLimit("登录设备数量已达上限，请前往 QQ 音乐官方客户端管理设备"),
    Banned("账号已被封禁，请联系 QQ 音乐官方客服"),
    RateLimited("登录操作过于频繁，请稍后再试"),
    Binding("账号绑定异常，请前往 QQ 音乐官方客户端处理"),
    Unsuccessful("登录未成功，请重试"),
    QrExpired("二维码已过期，请刷新二维码"),
    Refused("扫码登录已被拒绝，可重新开始登录"),
    Unexpected("登录出现异常，请稍后重试"),
    Unavailable("登录组件暂不可用，请安装包含完整登录组件的版本"),
}
