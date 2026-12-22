# T11 队列引擎

`:domain` 的 PlaybackQueue 是同步内存端口。QueueEngine 串行提交完整 QueueSnapshot，读者只能拿到不可变的 Snapshot 列表。QueueItem 使用独立 UUID 区分同曲多次入队，trackId 沿用 Track 的正 Long，mediaId 限 1–128 位 ASCII 字母、数字、下划线和连字符。调用方只传稳定标识，禁止授权值和播放地址。

## 操作语义

| 操作 | 规则 |
| --- | --- |
| current / snapshot | 空时当前项为 null。items 为编辑序，order 为播放序，currentEntryId 始终引用同一条目。 |
| peekNext(auto) / moveNext(auto) | 预览默认自动且无副作用。OFF 到尾返回 null，保留当前位置。ALL 到尾回首。ONE 自动返回当前，手动同 OFF。单项重播不压栈。 |
| movePrevious | 弹出最近离开的条目，空栈返回 null。上限 1024 次以控制循环播放时的存储开销。回退后前进按当时的播放序。 |
| enqueueNext / enqueueLast | 两序同时插到当前之后或末尾，空时首条成为当前；重复 UUID 失败。随机模式下显式插入仍遵守用户指定位置。 |
| move | 编辑序使用零基最终下标，越界失败，同位成功。顺序播放同步重排，随机播放保留原播放序。 |
| remove | 找不到返回 false。删除当前优先选播放序后继，尾项选前驱，与循环无关。移除历史中该 ID 和栈顶与当前重复的记录。 |
| clear / 删空 | 清除条目、两序、当前和历史，保留循环、随机开关和种子。 |
| setRepeatMode / setShuffle | 循环只改变前进规则。开启随机或更换种子时固定当前在首位，对其余编辑序用 java.util.Random(seed) 洗牌。同参数不重洗，关闭回到编辑序，保留历史。 |
| restore | 严格校验版本、两序、当前位置和历史。isValid() 拒绝历史栈顶等于当前项的快照，避免回退时停在原地。成功直接应用已存排列，不重算。失败返回 false 并重置为默认空队列。 |

## 持久化

QueueStore 使用账号代次独占的应用私有文件，由调用方分配路径、切换代次时停止旧写入并在登出时清理。只存稳定 ID 与播放状态，不复用账号凭据密钥。每实例串行读写，先校验完整镜像，再写同目录临时文件、同步文件描述符并原子替换。文件系统不支持原子移动时写入失败。CRC32 用于检测意外损坏。

v1 使用 DataOutputStream 大端格式。头部依次为魔数 0x45514D31、版本和负载 CRC32（各 4 字节）。负载依次为循环枚举名（writeUTF）、随机开关（1 字节）、种子（Long）、条目数（Int）、编辑序条目（UUID 两个 Long、trackId Long、mediaId writeUTF）、非空时当前 UUID、等长播放序 UUID、历史长度（Int）及从旧到新的历史 UUID。限制 50,000 项、文件 10 MiB。变更布局须升版。

无文件返回正常空队列。版本不符、校验或结构损坏、读取失败分别返回空快照和 VERSION、CORRUPT、IO。保存成功返回 null，失败返回 VERSION、INVALID 或 IO，保留旧文件。调用方应展示错误，避免将降级结果自动覆盖原文件。

## 播放接入

1. 在串行 IO 任务中 load，处理错误并 restore，再订阅 observe。首帧为订阅时快照，之后仅通知变化。跳过首帧自动保存，按提交顺序将后续快照交给单一写入任务。
2. 回调在派发线程锁外交付，应快速返回。释放时调用 close。回调抛出 Exception 或 Error 会取消该订阅。派发线程继续按序交付其余通知，在锁内复位 draining 后再抛出首个 Error。派发循环意外退出时也会在 finally 中持锁复位。播放引擎通过 current 和 entryId 识别切换，按需用 peekNext 预览。
3. 自然结束调用 moveNext(true)，手动下一首传 false。以返回值决定重播或停止，单曲重播没有状态变化，不会另发快照。上一首调用 movePrevious。播放位置、授权解析、Media3 和 UI 由上层处理。
