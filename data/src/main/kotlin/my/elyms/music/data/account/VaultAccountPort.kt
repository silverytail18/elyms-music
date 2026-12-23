package my.elyms.music.data.account

import java.util.concurrent.ConcurrentHashMap
import my.elyms.music.data.catalog.CatalogOwner
import my.elyms.music.domain.AccountPort
import my.elyms.music.domain.AccountScope
import my.elyms.music.domain.AccountSnapshot

/**
 * 基于 [AccountVault] 的生产 [AccountPort] 实现。
 * 仅对外暴露账号代次与昵称快照，并向同模块目录/歌词层提供 [CatalogOwner] 映射；
 * 退出时严格核对账号键与代次，不外泄任何凭据材料。
 */
internal class VaultAccountPort(
    private val vault: AccountVault
) : AccountPort {
    private val verifiedNicknames = ConcurrentHashMap<String, String>()

    fun rememberVerifiedNickname(account: String, nickname: String) {
        val clean = nickname.trim()
        if (account.isNotBlank() && clean.isNotEmpty()) {
            verifiedNicknames[account] = clean
        }
    }

    fun currentScope(): AccountScope? {
        val active = vault.pointer()
        val account = active.accountKey?.takeIf { it.isNotBlank() } ?: return null
        if (active.state != State.ACTIVE || active.generation <= 0L) return null
        return AccountScope(account, active.generation)
    }

    fun catalogOwner(): CatalogOwner? {
        val active = vault.pointer()
        val account = active.accountKey?.takeIf { it.isNotBlank() } ?: return null
        if (active.state != State.ACTIVE || active.generation <= 0L) return null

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
            false
        }
        val resolvedUin = uin
        val resolvedEncrypted = encryptedUin
        if (!borrowed || resolvedUin == null || resolvedEncrypted == null) return null
        return CatalogOwner(AccountScope(account, active.generation), resolvedUin, resolvedEncrypted)
    }

    override suspend fun current(): AccountSnapshot? {
        val active = vault.pointer()
        val account = active.accountKey?.takeIf { it.isNotBlank() } ?: return null
        if (active.state != State.ACTIVE || active.generation <= 0L) return null

        var storedNickname: String? = null
        val borrowed = try {
            vault.withSession(active) { bytes ->
                storedNickname = decodeStoredSession(bytes).nickname?.trim()?.takeIf { it.isNotEmpty() }
            }
        } catch (_: Exception) {
            false
        }
        if (!borrowed) return null
        val nickname = storedNickname ?: verifiedNicknames[account] ?: account
        return AccountSnapshot(AccountScope(account, active.generation), nickname)
    }

    override suspend fun logout(expected: AccountScope) {
        val active = vault.pointer()
        check(
            active.state == State.ACTIVE &&
                active.accountKey == expected.accountKey &&
                active.generation == expected.generation
        ) { "Account scope mismatch" }
        check(vault.logout(expected.generation)) { "Account logout rejected" }
        verifiedNicknames.remove(expected.accountKey)
    }
}
