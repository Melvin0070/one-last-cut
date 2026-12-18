# Order run log (T-006 app slice)

In the skeleton walk, open an order by accepting consent, then tap **Order run log**. The screen reads the injected `RunLog.forOrder` stream in storage-provided order and independently excludes entries without the current order ID. It shows diagnostic summaries, not raw records, photos, order or capture IDs, or device identifiers. It has no export or network path.

The current `AppGraph` still uses the existing in-memory `FakeRunLog`. The walk only records an unscoped backend self-test today, so the stock walkthrough correctly shows an empty per-order log. Capture and rectification entries in tests exercise the reader and are not seeded in the app.

Entries disappear on process death. There is no Room schema, durable writer, order deletion or session pruning integration, or JSONL export in this app slice. The production store belongs in `:orders` and must emit entries in append order. Full T-006 acceptance also needs real per-order module writers and verification through the viewer.
