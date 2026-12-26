# One Last Cut on the OnePlus CPH2717

21 December 2026 IST · Android 16 (API 36) · MediaTek MT6897 · 7.3 GiB RAM · 4 KiB pages

The phone was connected by USB for the observations below. The current release APK was built and checked but could not be installed before the handset disconnected from ADB. Tests used invented order numbers and dimensions. The device stayed on its existing network settings. The APK lacks the Internet permission. These observations cover one phone and do not establish accuracy on fabric, operation on an iQOO 16, camera release latency or accelerator performance.

## Reproduce the short demo

1. Tap **Try sample**. The app drafts four pieces for a size M blouse and solves two choices on this phone. The entered rectangle is 720 mm along the grain and 1,200 mm across.
2. The requested 24 in sleeves fail the area check. Even without gaps the pieces and edge margins require at least 741 mm of length at this width. This is a lower bound. Buying exactly that length would not guarantee a fit.
3. Scroll to the 6 in option. The app verifies all four outlines and reports 29 mm remaining along the grain beyond the edge margin. The diagram shows a placement, not an optimum.
4. Choose **Show customer**. The review states the change from 24 to 6 in. Try **Choose another** to return without approval, or **Approve demo only** to rehearse the marking check.
5. Acknowledge the practice notice, then tap **Start marking**. Each point belongs to the selected layout. Use the same upper-left origin throughout. The first coordinate runs right along the grain, the second runs down. Returning after an interruption requires another check.

Practice never writes an order or offers an approval PDF. **Four-way demo** opens the older exercise with three sleeve lengths and an offcut. It has separate illustrative marking instructions.

## Saved-order rehearsal

On the integrated debug build from `0c18c93`, a test reference and explicit consent opened a tape-only order. Inputs were 1,800 × 1,300 mm with a damaged strip from x = 0 to 200 mm and y = 0 to 1,300 mm. The solver kept an additional 10 mm around the damage. Body measurements in form order were 36, 30, 14, 14, 8, 11, 16, 7 and 5.5 inches, with a 6 inch alternative.

The requested 8 inch option showed 858 mm remaining. The approved PDF exported to local Downloads, rendered as one page, showed the exclusion, sleeve, margins and comparison code, and omitted the private reference. The code compares a plan and approval time. It does not authenticate the person who tapped. The read-aloud control accepted the request and changed to Repeat. Audible pronunciation and offline voice availability for both languages were not independently verified.

An in-place upgrade to earlier release rehearsal `5468a3e` retained the order. The latest release is `3ea57c9da`, SHA-256 `8ca23afd86de9228c19d62de5e1a9f582cc48e34945f13360192d73438b98f69`, signed with the debug key for rehearsal only. It passes APK signature, 16 KB alignment and no-Internet checks. The team release key was not available, so this APK is not submission-ready. It reopened at the cloth check and resumed at front point 2 of 78 after reconfirmation, with 404.446 mm from the left and 275.822 mm from the top. Only the test orders and the test download were removed.

The same rehearsal build exposed the back camera and **Take photo**. Android camera-service logs recorded connect, disconnect, reconnect and disconnect during Home, return and Back. A snapshot around one second after leaving still listed a camera client. This was not a timed CameraX CLOSED trial. Keep #34 open and follow [the diagnostics protocol](../plans/09-handset-checks.md). No picture of the surroundings was taken.

## Open acceptance work

| Tickets | What still needs evidence |
|---|---|
| #32–34, #89, #90 | Print and measure the six sheets, survey the table, collect the stills and run the camera protocol. Independently verify the physical layouts, including wrong fits and missed fits. |
| #45, #52–54 | The live scanner uses classic image processing. No approved model and reference pair is bundled. Backend candidates are untested. |
| #62–63 | On-device approval, recheck and privacy-minimized PDF work in the studio. Signed cards, QR verification and authenticated remote approval remain separate work. |
| #69, #71–74 | Verify the projection with surveyed cloth, try the markings with a tailor, test both voice packs, large text and one-handed use. Damage exclusion is pre-cut only. There is no live post-cut reconstruction. |
| #87, #91, #99 | Collect shop evidence and a second device session. Rehearse on the target handset with the final signing key. |
