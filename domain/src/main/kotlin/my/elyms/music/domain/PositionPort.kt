package my.elyms.music.domain

import java.util.UUID

data class ResumePosition(val positionMs: Long, val updatedAtMs: Long) {
    init { require(positionMs >= 0 && updatedAtMs >= 0) }
}

/** 按账号代次分配，阻塞读写由播放侧串行调度。null 表示无断点或清除。 */
interface PositionPort {
    fun load(entryId: UUID): ResumePosition?
    fun save(entryId: UUID, position: ResumePosition?): Boolean
}
