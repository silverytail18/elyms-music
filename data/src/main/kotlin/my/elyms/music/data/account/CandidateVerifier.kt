package my.elyms.music.data.account

import my.elyms.music.data.protocol.Playlists
import my.elyms.music.data.protocol.Tracks
import my.elyms.music.data.protocol.validPage

// Probe only with the borrowed candidate. Never fall back to an active session.
// Return null for unauthorized or incomplete reads. Propagate AuthStopped immediately.
internal fun interface CandidateProbe {
    fun read(candidate: Candidate): IdentityEvidence?
}

internal class IdentityEvidence(
    val account: String,
    val liked: Tracks,
    val privateLists: Playlists,
    val userConfirmed: Boolean
) {
    fun confirmed(): IdentityEvidence =
        if (userConfirmed) this else IdentityEvidence(account, liked, privateLists, userConfirmed = true)
}

internal class VerifiedCandidate(
    val account: String,
    val nickname: String,
    val evidence: IdentityEvidence
)

internal class CandidateVerifier(private val probe: CandidateProbe) {
    /** 仅核验候选归属与分页结构，不代用户确认；通过后返回待展示的候选昵称。 */
    fun verifyOwnership(candidate: Candidate): VerifiedCandidate? {
        if (candidate.account.isBlank() || candidate.bytes.isEmpty()) return null
        val evidence = probe.read(candidate) ?: return null
        if (candidate.account != evidence.account) return null
        val nickname = checkOwnership(evidence) ?: return null
        return VerifiedCandidate(evidence.account, nickname, evidence)
    }

    /** 显式确认后复核候选与归属，禁止未确认候选直接提交。 */
    fun verifyConfirmed(candidate: Candidate, verified: VerifiedCandidate, userConfirmed: Boolean): Boolean {
        if (!userConfirmed) return false
        if (candidate.account.isBlank() || candidate.bytes.isEmpty()) return false
        if (candidate.account != verified.account) return false
        val confirmedEvidence = verified.evidence.confirmed()
        return confirmedEvidence.userConfirmed && checkOwnership(confirmedEvidence) == verified.nickname
    }

    fun verify(candidate: Candidate): Boolean {
        val verified = verifyOwnership(candidate) ?: return false
        return verified.evidence.userConfirmed
    }

    private fun checkOwnership(evidence: IdentityEvidence): String? {
        val liked = evidence.liked
        val creator = liked.dirinfo.creator ?: return null
        if (liked.dirinfo.uin != null && liked.dirinfo.uin != evidence.account) return null
        val nickname = creator.nick?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (creator.musicid <= 0 || creator.musicid.toString() != evidence.account ||
            liked.dirinfo.dirid != 201 ||
            liked.code != 0 || liked.subcode != 0 || !liked.validPage(0)
        ) return null
        // A confirmed, owned directory with zero songs is a legitimate empty library.
        val lists = evidence.privateLists
        val owned = lists.bFinish && lists.total == lists.v_playlist.size && lists.v_playlist.all {
            it.uin == evidence.account && (it.creator == null || it.creator.musicid == creator.musicid)
        }
        return if (owned) nickname else null
    }
}
