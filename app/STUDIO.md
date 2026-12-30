# One Last Cut studio

The visual reference is [Samjha’s main homepage](https://github.com/Melvin0070/samjha/tree/87f68e5/src/components/landing). Onest and Anek sit on paper surfaces. Marigold marks progress, graphite marks actions and text carries every verdict. Workshop and fabric paintings were generated for this app. The tape edge is decorative.

| User | Goal | Acceptance check |
| --- | --- | --- |
| Tailor | Start a private order | Enter a reference, get consent and capture the cloth with CameraX. Return from Orders or delete the record and photo together. |
| Tailor | Compare sleeve lengths | Confirm or correct the scanned dimensions in mm. Enter blouse sizes in inches and optionally a shorter sleeve. Each choice needs its own checked layout. |
| Customer | Review the proposed change | See the photo, sleeve length and exact layout. Approve on this device or choose again. |
| Tailor | Transfer the approved outline | Confirm the same uncut cloth, measure from the top left and mark each highlighted point. After interruption, reconfirm the cloth and resume at the saved point. |
| Presenter | Record a walkthrough | Video demo uses synthetic measurements and an isolated in-memory run. It cannot create or approve a customer order. |

## Ownership

LiveStudio renders the current LiveTicket. LiveOrders serializes transitions and StudioStore writes each one to the hash-chained order store (decision 0026, proposed). A LiveTicket is rebuilt from those events and a draft of unconfirmed input. TicketFiles keeps the working photo under noBackupFilesDir; the store holds its own copy once the size is confirmed. Opening an order verifies its chain and documents first, and an order that does not verify is not continued. Orders stay on the device until deleted. Advancing or returning to Orders saves measurements. Each mark saves progress. Editing the cloth or sizes clears the selection, approval and progress.

Orders saved as JSON by earlier versions are imported on the next start. The JSON file is removed only after the imported chain verifies. A file that cannot be imported is kept and listed. An unfinished import needs the customer's approval again; a finished one opens as it was saved. Deleting an order, or all of them, removes the events, photos and run-log entries.

The run log records each cloth size: a camera estimate, a refused scan with its reason, a move to the tape, and the size the tailor confirmed. The studio has no screen for it yet; a refused scan is also shown on the cloth step.

LivePlanning puts the order to `OrderPlanner` in `core:planning`, which drafts the bundled plain darted blouse and unfolds four single-layer pieces. Each candidate must pass a placement check with a 10 mm edge guard and 3 mm gap. On a refused row, **What would fit?** looks for a shorter sleeve, the shortest plain length at this width and the pieces that clash. It runs only when tapped and can be stopped. Reopening checks the photo digest and replays the geometry. A timeout gives no approval action.

## Signed approval

Approving signs the step with a key in the Android Keystore. The check screen then shows whether that signature verifies, the key's protection level, the approval code and the key ID. Marking starts only from an approval that is signed and verifies (decision 0031, proposed). An unsigned one, including any made before signing existed, asks for a new approval. A record or signature that does not verify is named "Not verified" with the step at fault, and the order is not continued. The signature is checked again when the app comes back to the front and after a refused action. A key outside StrongBox is shown with the reason, and the run log records it, or the cause of an unsigned approval.

**Share approval card** makes one A5 page as a picture or PDF from the record and hands it to another app. It prints the order number, not the name. The drawing on it is the recorded plan of the approved layout. The customer may have seen the same pieces on the photo of the cloth; that picture is not recorded, so the signature does not cover it. **Share signature file** sends the signed step and the public key. **Check a card**, on the orders screen, scans or opens a card made on this phone, or a signature file from any phone. A card whose order was changed or taken back is headed "Signed, but no longer stands". A signature file is headed "Signature matches the key in this file", with whether the key is this phone's or unknown, never "Verified". A second phone can check which key signed, not whose phone it is, nor the picture or the sizes. The files are derived and are cleared at the next start.

OpenCV draws and reads the code. Where it does not load, the card says it has no QR code and scanning says the card was not checked. The Android Keystore, OpenCV and the PDF writer do not run in JVM tests, so those tests use keys in memory, expect no code, and draw the page to a bitmap. `SignedCardCheck` runs the real ones on a device: it approves an order of its own, makes and shares the card, reads it back and deletes the order. Install the debug app and its test APK, then run `adb shell am instrument -w -e olc_check card com.onelastcut.app.test/com.onelastcut.app.DebugPreviewInstrumentation`. It prints the key level and whether the QR code was read back.

## Camera measurement

From the order camera, choose **Set up automatic measurement**. Save the marker PDF, print at 100%, tape down all six sheets and enter the six check bars and eleven centre distances. Repeat setup if the markers move. Use a flat contrasting mat. Keep the grain parallel to the marker rows, at least 70 mm between the cloth and each sheet and 30 mm inside the left and right marker centres. Photograph all six tags from overhead.

With a surveyed table the order camera coaches. It outlines the markers it sees, shows a level and the first thing to fix, and takes the photo by itself after every check has held for half a second. The button skips that wait, not the checks, and says why it refuses. The saved photo then goes through the audited path of `vision:rectify` (decision 0028, proposed). A size from it reads "Audited photo · lens not checked", with the worst marker error, the angle and the 10 mm guard. A photo the audit refuses gets no size: the screen gives the cause and what to do. Tape entry is always open.

After colour has sized a photo, an installed test model outlines the cloth for itself and the two are compared (decision 0030, proposed). The cloth step says whether it agrees, disagrees and where, or could not check and why, and the run log records it. An ordinary build has no model and says so. The photo and the colour reading are saved before the model runs. A disagreement holds the cloth until the tailor retakes the photo, uses the tape only, or answers every numbered place. The model's outline is never a size, and its agreement changes no label or guard.

The older estimate below stays for two cases, and is saved and shown as "Photo estimate, not audited" with its reason: the phone does not describe its lens or the exposure, or marker detection does not run. It also outlines cloth on a table with no survey, without a size.

KitCorners reads the six printed bit patterns in Kotlin. Some ARM emulators cannot load native OpenCV (see `vision/rectify/README.md`), so this estimate path does not depend on it and uses Android Matrix for perspective correction. Four tag centres define the mapping. Two centres and all 24 side lengths check it against solveSurvey. ClassicMatSegmenter traces the 0.5 mm raster. The crop must fit 4096 pixels per side and 8.1 million pixels overall. Only plain rectangular outlines without detected holes get a size proposal. Without table scale only an approximate outline is possible. Check the highlighted edges, correct either measurement and confirm. The original estimate stays with the photo.

This is an editable estimate for a manual order. It does not establish a verified survey anchor or a calibrated device profile. The layout checks geometric clearance on those inputs. Marking covers the cut outlines only. Check physical dimensions, curves, darts and seams against the pattern before cutting. Device accuracy has not been measured.
