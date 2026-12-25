package net.appsvc.bud.catalog

/** One local Go batch per call. Only parent-initiated scans may run tagging. */
internal fun Library.completeMetadata(current: () -> Boolean = { true }) {
    var after = ""
    while (current() && !Thread.currentThread().isInterrupted) {
        after = tagNext(after)
        if (after.isEmpty()) return
    }
}
