# Table survey (T-402)

`TableSurveyScreen` checks the tape and print-bar readings and hands a solved but unsaved draft to its host. `solveSurvey` is also usable independently. A refusal never produces a draft. If the optional readings point to one wrong measurement, they only inform the retry: the fit with that measurement omitted is never accepted as a survey.

In addition to the specified 1.0 mm RMS limit, the prototype refuses any individual residual above 1.0 mm. This provisional threshold prevents RMS averaging from masking an individually inconsistent reading. It does not bound centre error or detect all bad readings, especially if several errors agree with one another. With eleven readings the app names a group, not a specific bad reading. The threshold needs architecture-owner and field validation.

`saveSurvey` requires an accepted anchor bound to that exact draft and an insert-only `SurveyStore`. It passes the original readings, solved centres in micrometres, fit residuals, and anchor evidence to the store. The store test uses a recording adapter, not Room.

Before the anchor we refuse centres closer than 120 mm, because their black-border squares overlap regardless of rotation. Before writing, we check positive separation of the actual 120 mm rotated squares using the stored centres. These checks do not replace the anchor's physical print and image audit.

`aggregateAnchorRotations` implements only the rotation median from capture architecture §3. It takes exactly three reports from a future trusted per-exposure audit, each bound to the same solved draft with exactly one finite table-frame orientation for each of T0–T5. It refuses repeated exposure IDs or repeated original-still hash metadata. A producer must use a stable ID for the physical exposure and metadata from the original still, not mint a new ID when an image is reprocessed or copied. Distinct metadata is a consistency check, not proof of independent captures. The median cuts the circle at the unique gap larger than a half-turn and returns angles in `[-π, π)`. If there is no such gap, it refuses rather than picking a branch. This is not a physical agreement tolerance.

The aggregate leaves the tape-fit centres unchanged and does not choose an anchor photo. It produces no `AcceptedSurveyAnchor`, does not audit pixels, and does not wire any camera or persistence path. A real anchor still needs the original capture and photo acceptance requirements, and `saveSurvey` still checks the rotated footprints. `CameraJpeg`, readiness, or three metadata records alone are not audit evidence. The JVM tests exercise the aggregation using synthetic reports only.

Still required to close #33:

- App navigation to the survey and replacement of `Canned.survey` with the current table's saved survey.
- A real gated three-still anchor capture and audit that derives tag rotations without re-estimating centres.
- The immutable `orders` Room row and active-table selection from architecture §06.2.3, plus an agreed rotation handoff to rectification (the shared `TableSurvey` does not carry rotations).
- Phone validation with a real kit and tape. JVM tests use synthetic geometry and do not establish measurement accuracy.

# Camera transport (T-403 prerequisite)

`CameraXSession` is deliberately not wired into the app and does not implement `CaptureController`. A screen owner supplies a `Preview.SurfaceProvider` and a serial background analysis executor, requests camera permission, calls `start()` only when visible and resumed, calls `stop()` when leaving the screen, and calls `close()` on disposal. The lifecycle observer also stops on pause and closes on destroy. Start is explicit after resume. The adapter uses the default rear camera, exact 1280 × 960 YUV analysis (no size fallback, at most 15 deliveries per second), and a single explicit in-memory JPEG shutter. Preview and still sizes are negotiated within CameraX's 4:3 group, which can include near-ratios; neither size is guaranteed. An unsupported camera/use-case combination refuses binding. No GPU, extensions, or auto-shutter logic is installed.

`Ready` means bound, not that any capture gate passed. `CameraJpeg` carries actual bytes, frame dimensions, rotation and the raw JPEG proxy's `ImageInfo` timestamp. CameraX may reconstruct the proxy, so this timestamp is not necessarily exposure time and must not be used for sensor correlation. The JPEG is not a `Still` or evidence that the photo is fit for measurement. Integration must provide the memory/storage preflight, private saver, capture metadata and gate evidence required by the shared contract. The owner must not retain an analysis frame or its planes. No image is saved by this adapter.

Stop does not wait for the analysis executor. A frame admitted immediately before stop may enter or finish the analysis callback after stop returns. Future screen/controller wiring must discard results from old generations before publishing to the UI or measurement pipeline. For example, create a new adapter with a callback that captures the screen's generation token, invalidate the token at stop, and check it again on the main thread before publishing.

The plain JVM regressions check transport call ordering. `./gradlew :vision:capture:testDebugUnitTest --tests '*CameraXSessionTest'` runs the Android bridge regressions on Robolectric (API 35). They exercise the Android main executor, permission check, lifecycle and LiveData with real CameraX use-case objects, a controlled provider/capture boundary, and synthetic still proxies. They check permission revocation while waiting for the provider, explicit restart after pause, one shutter request, proxy closure, and release of only the bound use cases. They do not run `ProcessCameraProvider` or Camera2, deliver analysis frames, or establish that a JPEG is usable for measurement.

Before closing #34, wire the actual capture screen and on a handset timestamp screen exit and camera close using a monotonic clock (e.g. record `CameraState.Type.CLOSED` from a separate diagnostic observer). Repeat navigation away and pause with preview and a pending still, show closure within 200 ms, and attach the device logs. No physical release latency was measured by these tests, and an emulator would not establish that target either.
