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
)

internal class CandidateVerifier(private val probe: CandidateProbe) {
    fun verify(candidate: Candidate): Boolean {
        if (candidate.account.isBlank() || candidate.bytes.isEmpty()) return false
        val evidence = probe.read(candidate) ?: return false
        if (candidate.account != evidence.account || !evidence.userConfirmed) return false
        val liked = evidence.liked
        val creator = liked.dirinfo.creator ?: return false
        if (liked.dirinfo.uin != null && liked.dirinfo.uin != evidence.account) return false
        if (creator.musicid <= 0 || creator.musicid.toString() != evidence.account ||
            creator.nick.isNullOrBlank() || liked.dirinfo.dirid != 201 ||
            liked.code != 0 || liked.subcode != 0 || !liked.validPage(0)) return false
        // A confirmed, owned directory with zero songs is a legitimate empty library.
        val lists = evidence.privateLists
        return lists.bFinish && lists.total == lists.v_playlist.size && lists.v_playlist.all {
            it.uin == evidence.account && (it.creator == null || it.creator.musicid == creator.musicid)
        }
    }
}
