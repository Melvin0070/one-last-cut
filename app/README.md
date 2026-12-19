# Order run log (T-006 app slice)

In the skeleton walk, open an order by accepting consent, then tap **Order run log**. The screen reads the injected `RunLog.forOrder` stream in storage-provided order and independently excludes entries without the current order ID. It shows diagnostic summaries, not raw records, photos, order or capture IDs, or device identifiers. It has no export or network path.

An empty report before intake means no rows were recorded for that order. After **Next: photograph the cloth**, the walk records the actual return values from its canned capture and rectification calls, in that order. These are fixture diagnostics, not camera measurements or permission to cut. An unavailable report is different from an empty one: the viewer removes stale rows and offers a retry by closing and reopening the report.

The debug application injects one `:orders` Room run log per process into the all-fixture graph. Committed diagnostics can survive process death in app-private, disposable cache; non-debug builds and the default test graph keep them in memory. Skeleton order IDs do not resume after restart. Real-order diagnostic retention and deletion, real module writers, and JSONL export are not wired by this app slice.
