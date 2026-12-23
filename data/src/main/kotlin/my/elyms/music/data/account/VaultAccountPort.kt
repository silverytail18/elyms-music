package my.elyms.music.data.account

import java.util.concurrent.ConcurrentHashMap
import my.elyms.music.data.catalog.CatalogOwner
import my.elyms.music.domain.AccountPort
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.AccountSnapshot

/**
 * 脱敏账号状态读取异常：当无法确认当前是否已退出（例如凭据库暂时不可读、
 * 活动会话解封或解析异常、并发换代重试耗尽）时抛出，不附原始原因或凭据信息。
 * 宿主收到该异常时须撤下旧界面但严禁销毁既有账号数据。
 */
class AccountUnavailableException : IllegalStateException("Account state unavailable")

/**
 * 基于 [AccountVault] 的生产 [AccountPort] 实现。
 * 仅在明确确认非活动（[State.INACTIVE]）时返回 null；借用期间指针变化时重读；
 * 无法确认活动会话有效性时抛出脱敏 [AccountUnavailableException]，避免宿主误判退出销毁数据。
 */
internal class VaultAccountPort(
    private val vaultProvider: () -> AccountVault
) : AccountPort {
    constructor(vault: AccountVault) : this({ vault })

    private val verifiedNicknames = ConcurrentHashMap<String, String>()

    fun rememberVerifiedNickname(account: String, nickname: String) {
        val clean = nickname.trim()
        if (account.isNotBlank() && clean.isNotEmpty()) {
            verifiedNicknames[account] = clean
        }
    }

    fun currentScope(): AccountScope? {
        val vault = try {
            vaultProvider()
        } catch (_: Exception) {
            return null
        }
        val active = try {
            vault.pointer()
        } catch (_: Exception) {
            return null
        }
        val account = active.accountKey?.takeIf { it.isNotBlank() } ?: return null
        if (active.state != State.ACTIVE || active.generation <= 0L) return null
        return AccountScope(account, active.generation)
    }

    fun catalogOwner(): CatalogOwner? {
        val vault = try {
            vaultProvider()
        } catch (_: Exception) {
            return null
        }
        repeat(MAX_READ_ATTEMPTS) {
            val active = try {
                vault.pointer()
            } catch (_: Exception) {
                return null
            }
            if (active.state == State.INACTIVE) return null
            val account = active.accountKey?.takeIf { it.isNotBlank() } ?: return null
            if (active.generation <= 0L) return null

            var uin: String? = null
            var encryptedUin: String? = null
            val borrowed = try {
                vault.withSession(active) { bytes ->
                    val session = decodeStoredSession(bytes).session
                    val resolvedUin = session.musicid.toString()
                    if (session.musicid > 0L && resolvedUin == account) {
                        uin = resolvedUin
                        encryptedUin = session.encryptUin?.takeIf { it.isNotBlank() } ?: resolvedUin
                    }
                }
            } catch (_: Exception) {
                return null
            }
            if (borrowed) {
                val resolvedUin = uin ?: return null
                val resolvedEncrypted = encryptedUin ?: return null
                return CatalogOwner(AccountScope(account, active.generation), resolvedUin, resolvedEncrypted)
            }
            // 借用期间指针发生变化（刷新或换代），继续重读当前指针。
        }
        return null
    }

    override suspend fun current(): AccountSnapshot? {
        repeat(MAX_READ_ATTEMPTS) {
            val vault = try {
                vaultProvider()
            } catch (_: Exception) {
                throw AccountUnavailableException()
            }
            val active = try {
                vault.pointer()
            } catch (_: Exception) {
                throw AccountUnavailableException()
            }
            if (active.state == State.INACTIVE) return null

            val account = active.accountKey?.takeIf { it.isNotBlank() }
                ?: throw AccountUnavailableException()
            if (active.generation <= 0L) throw AccountUnavailableException()

            var storedNickname: String? = null
            val borrowed = try {
                vault.withSession(active) { bytes ->
                    storedNickname = decodeStoredSession(bytes).nickname?.trim()?.takeIf { it.isNotEmpty() }
                }
            } catch (_: Exception) {
                throw AccountUnavailableException()
            }
            if (borrowed) {
                val nickname = verifiedNicknames[account] ?: storedNickname ?: account
                return AccountSnapshot(AccountScope(account, active.generation), nickname)
            }
            // 借用期间指针发生变化（刷新、切号或退出），重读并再次核验，不把换代竞争当成访客。
        }
        throw AccountUnavailableException()
    }

    override suspend fun logout(expected: AccountScope) {
        val vault = try {
            vaultProvider()
        } catch (_: Exception) {
            throw AccountUnavailableException()
        }
        val active = vault.pointer()
        check(
            active.state == State.ACTIVE &&
                active.accountKey == expected.accountKey &&
                active.generation == expected.generation
        ) { "Account scope mismatch" }
        check(vault.logout(expected.generation)) { "Account logout rejected" }
        verifiedNicknames.remove(expected.accountKey)
    }

    private companion object {
        const val MAX_READ_ATTEMPTS = 8
    }
}
