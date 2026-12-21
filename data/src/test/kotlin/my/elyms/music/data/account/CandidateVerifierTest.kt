package my.elyms.music.data.account

import my.elyms.music.data.protocol.*
import org.junit.Assert.*
import org.junit.Test

internal fun fakeIdentity(
    account: String = "7", owner: Long = 7, confirmed: Boolean = true,
    total: Int = 0, privateOwner: String = "7", likedOwner: String? = null
): IdentityEvidence {
    val directory = Directory(1, 201, "liked", uin = likedOwner, creator = Creator(owner, "demo"))
    return IdentityEvidence(
        account, Tracks(directory, emptyList(), 0, total, 0),
        Playlists(1, true, listOf(Directory(2, 3, "private", uin = privateOwner))), confirmed
    )
}

class CandidateVerifierTest {
    private val candidate = Candidate("7", byteArrayOf(4))

    @Test fun requiresExactPositiveDecimalAccount() {
        val max = Long.MAX_VALUE
        for ((raw, id) in listOf("$max" to max, "0$max" to max, "-1" to -1L, "0" to 0L)) {
            val verifier = CandidateVerifier { fakeIdentity(raw, id, privateOwner = raw) }
            assertEquals(raw == "$max", verifier.verify(Candidate(raw, byteArrayOf(4))))
        }
    }

    @Test fun acceptsOwnedEmptyLibraryAndBorrowsCandidate() {
        val verifier = CandidateVerifier {
            assertSame(candidate, it)
            fakeIdentity()
        }
        assertTrue(verifier.verify(candidate))
    }

    @Test fun rejectsShellWrongIdentityAndFailedReads() {
        for (evidence in listOf(null, fakeIdentity(account = ""), fakeIdentity(account = "8"),
            fakeIdentity(owner = 8), fakeIdentity(privateOwner = "9"), fakeIdentity(total = 1),
            fakeIdentity(likedOwner = "8"), fakeIdentity(confirmed = false))) {
            assertFalse(CandidateVerifier { evidence }.verify(candidate))
        }
        assertFalse(CandidateVerifier { error("must not probe") }.verify(Candidate("7", byteArrayOf())))
    }
}
