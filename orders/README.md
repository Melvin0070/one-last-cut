# Orders run log

The app composition root can call `com.onelastcut.orders.openRunLog(context, scope, onWriteFailure)` and give the returned `RunLog` to producers and the viewer. Use one instance and a process-lifetime coroutine scope with a `Job`. The database uses the application context's private `noBackupFilesDir`, with no export or Android component exposing it. It is separate from any future order/event database and never contributes to a verdict or order transaction.

`record` does not wait for disk. The bounded FIFO has one writer. Calls made in sequence are inserted in that order, regardless of the entry timestamps; concurrent calls are ordered by successful enqueue. A full queue rejects the newest call and reports `QUEUE_FULL` on the caller. Recognized SQLite storage failures drop the affected write and report `STORAGE_UNAVAILABLE` on the IO worker. Notifications are not a commit acknowledgement and have no ordering guarantee across threads. The callback must be thread-safe and non-throwing. Programming failures propagate through the writer's coroutine; reads do not turn failures into empty results. Cancelling the scope closes Room and can discard outstanding writes. Committed entries are readable after reopening.

On a successful write, storage removes unscoped entries older than 30 days and retains at most the newest 500 unscoped entries by insertion order. The stored JSON is a private, lossless payload for the shared model, not the flat JSONL export format. App wiring, JSONL export, and pruning tied to the future order-deletion lifecycle are outside this slice.

`./gradlew :orders:testDebugUnitTest` runs the generated Room DAO with native SQLite via Robolectric (Android API 35). The reopen test cancels the owning scope, closing Room, then opens a new Room instance on the same on-disk file. It does not kill an Android process or exercise a physical device, the release APK's R8 output, or app wiring.

## Order replay prerequisite (T-601)

`replayOrder` is an internal, pure projection of one order's decoded, committed history in sequence order. Hold the supplied history and nested payload values stable for the call. It checks sequence, order ownership, declared links, event/payload pairing, refs, and workflow transitions. It returns the first rejection, not a projection of the accepted prefix. Starting again from the same committed prefix needs no previous projection, clock, cache, or Android state.

This is not chain verification. It does not parse or canonicalise bytes, recompute hashes, verify signatures or documents, or know whether events are missing from the tail. Integrations must perform the applicable audit checks on the same snapshot. The resume step and recorded cut IDs describe progress, not marking permission, live cloth freshness, or proof that all planned pieces were cut. Board membership, required piece IDs, and document facts require the corresponding records, not just event refs.

Historical cards may be issued after close for earlier eligible events without changing the order's terminal state. New flaws and stale-plan refusals prevent continuing with an old layout. The pure JVM replay tests exercise supplied prefixes and do not simulate Android process death. Room order storage, crash recovery, app wiring, and canonical/signature work remain separate.
