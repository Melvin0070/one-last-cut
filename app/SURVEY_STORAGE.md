## Survey persistence seam (T-402 partial)

`SurveyStorageAdapter` takes a solved table and its accepted anchor through capture's `saveSurvey` gate, then writes the gated evidence with the orders Room store on an IO dispatcher. The gate's synchronous acknowledgment is only local staging. Callers get `Saved(id)` only after the suspending insert succeeds, not the capture-side geometry. Read the record from orders for the canonical geometry. The adapter never activates the row.

The adapter rejects a canonical half-even centre that differs from the centre the gate checked. It also rejects angles that cannot be represented and rechecks the clearance using the stored microdegree rotations. This preserves the gate's geometry rule after rounding, not the accuracy of the tape readings or photograph.

There is no app survey screen or anchor source wired to this adapter. The test anchor is synthetic, and capture still needs a genuine photo audit before the app can offer measured survey saving.
