## Survey persistence seam (T-402 partial)

`SurveyStorageAdapter.saveVerified` requires an opaque `VerifiedSurveyAnchor` and the exact solved draft instance used to acquire it. Capture's `saveVerifiedSurvey` rejects a different instance even if its readings and fit match. Its synchronous acknowledgment only stages the record. The adapter converts it to canonical units and returns `Saved(id)` only after the suspending Room insert succeeds. It does not replace an existing ID or change active selection.

The app adapter no longer accepts `AcceptedSurveyAnchor`. Its previous entry had no production callers. This change does not migrate or certify existing rows: the current Room document stores the original anchor digest but has no audit provenance marker. The adapter does not store JPEG bytes or verify an image independently.

The adapter rejects a canonical half-even centre that differs from the centre the capture gate checked. It also rejects angles that cannot be represented and rechecks the clearance using the stored microdegree rotations. This preserves the gate's geometry rule after rounding, not the accuracy of the tape readings or photograph.

The only verified anchor producer is capture-internal `SurveyAnchorAcquisition`; its internal `AnchorAcquisitionPhase.Accepted` contains a privately constructed `VerifiedSurveyAnchor`. The app needs a capture-owned handoff delivering the exact draft and its opaque anchor from a trusted original saver and pixel auditor. No screen, producer, or audit was added here. Capture's acquisition tests cover reference binding with synthetic input; the app's tests use legacy fixtures only for canonical conversion and generated Room persistence, not as evidence that the verified path ran or that a physical survey passed.
