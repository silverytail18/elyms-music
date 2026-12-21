package my.elyms.music.data.protocol

internal enum class Operation { LOGIN, PLAYLISTS, DETAIL, PLAYBACK, LYRICS, SEARCH }
internal enum class Layer { TRANSPORT, ENVELOPE, CALL, DATA, ITEM }
internal enum class Signal { REGION, CHALLENGE, DEVICE_LIMIT, RATE_LIMIT, NETWORK, MALFORMED, EMPTY_ADDRESS }
internal enum class ResultKind(val stopAutomatic: Boolean = true) {
    Success(false), RegionDenied, ChallengeStopped, Expired, ObservedUnknown,
    Network, SchemaChanged, NeedsReview, Unknown
}

internal fun classify(
    operation: Operation, layer: Layer, code: Int?, signals: Set<Signal> = emptySet()
): ResultKind {
    val login = operation == Operation.LOGIN && layer in setOf(Layer.CALL, Layer.DATA)
    return when {
        Signal.REGION in signals -> ResultKind.RegionDenied
        signals.any { it in setOf(Signal.CHALLENGE, Signal.DEVICE_LIMIT, Signal.RATE_LIMIT) } ||
            (login && code in setOf(20279, 104604, 20277, 20278, 20450)) -> ResultKind.ChallengeStopped
        login && code in setOf(1000, 104401, 104400) -> ResultKind.Expired
        operation == Operation.PLAYBACK && code == 104003 ||
            operation == Operation.SEARCH && code == 2001 -> ResultKind.ObservedUnknown
        Signal.NETWORK in signals -> ResultKind.Network
        Signal.MALFORMED in signals || code == null -> ResultKind.SchemaChanged
        Signal.EMPTY_ADDRESS in signals -> ResultKind.NeedsReview
        code == 0 -> ResultKind.Success
        else -> ResultKind.Unknown
    }
}

internal class SchemaGuard {
    private val failures = mutableMapOf<Operation, MutableSet<String>>()

    @Synchronized fun record(operation: Operation, objectId: String, result: ResultKind): Boolean {
        val ids = failures.getOrPut(operation) { mutableSetOf() }
        if (ids.size < 3) {
            if (result == ResultKind.SchemaChanged) ids.add(objectId) else ids.clear()
        }
        return ids.size >= 3
    }
}
