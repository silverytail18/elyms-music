package my.elyms.music.data.account

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask

internal enum class Channel { QQ_OAUTH, QR }
internal enum class State { INACTIVE, ACTIVE }
internal enum class LogoutLoss { LOCAL_SESSION, PRIVATE_LIBRARY, QUEUE_AND_POSITION, HISTORY, SEARCH_HISTORY, PRIVATE_LYRICS, MEDIA_CACHE }

internal data class Active(
    val accountKey: String? = null, val generation: Long = 0, val state: State = State.INACTIVE,
    val revision: Long = 0, val channel: Channel? = null
)

// 仅失效退出持有该标记。新登录与主动退出都创建无标记的新镜像。
internal enum class ExpiryNotice { PENDING, SHOWN }

internal data class VaultImage(
    val active: Active = Active(), val counter: Long = 0, val rows: List<SealedRow> = emptyList(),
    val expiryNotice: ExpiryNotice? = null
)

// The store monitor serializes publication, key creation and garbage collection.
// A transaction must leave the previous image intact if it throws.
internal interface VaultStore {
    fun read(): VaultImage
    fun transaction(change: (VaultImage) -> VaultImage)
}

internal class MemoryStore(private val beforePublish: () -> Unit = {}) : VaultStore {
    private var image = VaultImage()
    @Synchronized override fun read() = image

    @Synchronized override fun transaction(change: (VaultImage) -> VaultImage) {
        val next = change(image)
        check(next.counter >= image.counter && next.active.generation == next.counter)
        beforePublish()
        image = next
    }
}

internal class AccountVault(private val store: VaultStore, private val keys: KeyProvider) {
    private val flights = ConcurrentHashMap<Active, FutureTask<Active?>>()
    private var blocked = false

    init {
        synchronized(store) {
            val image = store.read()
            val selected = image.rows.singleOrNull { it.matches(image.active) }
            if (image.active.state == State.ACTIVE) {
                if (selected == null) throw VaultCorruptedException()
                val key = keys.find(selected.alias) ?: throw VaultCorruptedException()
                unseal(image.active, selected, key).fill(0)
            } else {
                // 非活动态开放前先核对残留密钥别名：
                // - 若密钥库暂时不可读，不吞异常，交由 VaultHolder 按暂时不可用延后重试；
                // - 若存在代次 >= 当前 counter 的残留别名（或零代空库下仍有本应用别名），
                //   说明主镜像缺失或水位落后，禁止直接清键后开放低代次登录，转交受控单调恢复。
                val residualAliases = keys.aliases().filter { it.startsWith(KEY_PREFIX) }
                val maxKeyGen = residualAliases
                    .mapNotNull { it.removePrefix(KEY_PREFIX).toLongOrNull() }
                    .maxOrNull() ?: 0L
                if ((maxKeyGen > 0L && maxKeyGen >= image.counter) ||
                    (image.counter == 0L && residualAliases.isNotEmpty())
                ) {
                    throw VaultCorruptedException()
                }
            }
            val keep = listOfNotNull(selected)
            if (image.rows != keep) {
                try {
                    store.transaction { it.copy(rows = keep) }
                } catch (_: java.io.IOException) {
                    throw VaultReadException()
                }
            }
            // 启动期孤儿别名清扫失败不得回退或重置已验证通过的活动主镜像；下次启动或登录再重试。
            sweepBestEffort(selected?.alias)
        }
    }

    private fun sweepBestEffort(keep: String?) {
        val aliases = try {
            keys.aliases()
        } catch (_: Exception) {
            return
        }
        for (alias in aliases) {
            if (alias.startsWith(KEY_PREFIX) && alias != keep) {
                try {
                    keys.destroy(alias)
                } catch (_: Exception) {
                    // 单个孤儿别名清理失败不中断其余清理，也不影响主镜像有效性。
                }
            }
        }
    }

    fun pointer(): Active = synchronized(store) { store.read().active }

    // Takes ownership of the buffer, including on rejection or rollback.
    fun login(
        expectedGeneration: Long, account: String, channel: Channel, bytes: ByteArray,
        stillValid: () -> Boolean = { true }
    ): Active = synchronized(store) {
        try {
            require(account.isNotBlank())
            val previous = store.read()
            check(previous.counter == expectedGeneration)
            val generation = Math.incrementExact(previous.counter)
            val next = Active(account, generation, State.ACTIVE, 1, channel)
            val alias = KEY_PREFIX + generation
            val key = keys.create(alias)
            try {
                val row = seal(next, key, bytes)
                store.transaction {
                    check(it.active == previous.active && stillValid())
                    VaultImage(next, generation, listOf(row))
                }
            } catch (failure: Throwable) {
                keys.destroy(alias)
                throw failure
            }
            blocked = false
            // After commit a failed deletion must not report the new login as rolled back.
            // Orphan aliases are retried at startup.
            sweepBestEffort(alias)
            next
        } finally {
            bytes.fill(0)
        }
    }

    fun withSession(expected: Active, consume: (ByteArray) -> Unit): Boolean = synchronized(store) {
        val image = store.read()
        if (blocked || image.active != expected || expected.state != State.ACTIVE) return false
        val row = image.rows.single { it.matches(expected) }
        val bytes = unseal(expected, row, checkNotNull(keys.find(row.alias)))
        try {
            consume(bytes)
            true
        } finally {
            bytes.fill(0)
        }
    }

    // Request-driven. The supplier runs outside the writer lock so logout can win.
    fun refresh(expected: Active, remainingMs: Long, renew: () -> ByteArray): Active? {
        if (remainingMs >= 300_000 || expected.state != State.ACTIVE) return null
        val task = FutureTask<Active?> {
            if (pointer() != expected) return@FutureTask null
            val bytes = renew()
            try {
                synchronized(store) {
                    if (blocked || store.read().active != expected) return@synchronized null
                    val next = expected.copy(revision = Math.incrementExact(expected.revision))
                    val key = checkNotNull(keys.find(KEY_PREFIX + expected.generation))
                    val row = seal(next, key, bytes)
                    store.transaction {
                        check(it.active == expected)
                        it.copy(active = next, rows = listOf(row))
                    }
                    next
                }
            } finally {
                bytes.fill(0)
            }
        }
        val existing = flights.putIfAbsent(expected, task)
        if (existing != null) return existing.get()
        return try {
            task.run()
            task.get()
        } finally {
            flights.remove(expected, task)
        }
    }

    fun expiryNotice(): ExpiryNotice? = synchronized(store) { store.read().expiryNotice }

    fun consumeExpiryNotice(): Boolean = synchronized(store) {
        val image = store.read()
        if (image.active.state != State.INACTIVE || image.expiryNotice != ExpiryNotice.PENDING) return false
        store.transaction { it.copy(expiryNotice = ExpiryNotice.SHOWN) }
        true
    }

    fun logout(expectedGeneration: Long, expired: Boolean = false): Boolean = synchronized(store) {
        val image = store.read()
        if (image.counter != expectedGeneration || image.active.state != State.ACTIVE) return false
        blocked = true
        try {
            val generation = Math.incrementExact(image.counter)
            store.transaction {
                VaultImage(Active(generation = generation), generation,
                    expiryNotice = if (expired) ExpiryNotice.PENDING else null)
            }
        } finally {
            blocked = false
        }
        sweepBestEffort(null)
        true
    }
}
