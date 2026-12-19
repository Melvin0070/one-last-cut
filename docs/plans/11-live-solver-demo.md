# One Last Cut: test and record this APK

> **Use the verified replacement:** `prototype-ef4a2d8/One-Last-Cut-prototype.apk`, SHA-256 `14d8b0469bfadf8500566055943e580788d4b38898fa99c925061a801e03ebd0`. The original 0857491 APK exhausted both solver deadlines on the offline emulator. The smaller teaching fixtures in [PR #183](https://github.com/Melvin0070/one-last-cut/pull/183) passed the full offline API 35 emulator walkthrough. The physical-phone check is still needed.

**Exact replacement source:** `ef4a2d8f6201283f2aa27cec02a3bde0f3e2ba13`; [required CI run 50473267184](https://github.com/Melvin0070/one-last-cut/actions/runs/50473267184). The packaged file above is the local debug-signed prototype, not an unsigned release. Minimum Android 12/API 31, arm64. An older installation signed with a different key cannot be updated by this file; use a clean dedicated test device, or explicitly arrange an uninstall of the old test install once data is safe. The private GitHub Actions link is not a public judge download link.

**Evidence:** 50 app tests passed. The installed emulator APK matched the staged bytes by SHA-256. The offline emulator run verified consent, computed FIT with anchors, computed NO FIT with no approval path, refusal, and approval with no cutting authorization. Package signature, 16 KB ZIP alignment, and no `INTERNET` permission were verified. No physical handset run or field results. Follow the checklist below and record only steps that pass on the exact APK you plan to share.

## 90-second demo and offline acceptance

1. On a compatible physical device, record device model, Android version, exact APK SHA-256. Install from the exact file, turn on airplane mode with Wi-Fi and mobile data off, then open One Last Cut. Record a continuous take with the screen readable. If any step fails, note it before publishing.
2. Tap **Start sample solver**. Show that **Continue to sample geometry** is disabled until **I understand this is a demo only** is checked. Say: “No customer data or camera. Two built-in examples.”
3. Continue. Show two 60 × 60 mm panels, a 10 mm grid, 5 mm guard, and 10 mm gap. Tap **Run layout solver**. Say: “The phone is computing both cases now, offline.”
4. On results, show **FIT · Verified layout** on 190 × 115 mm and its two panel anchors. Then show **NO FIT · Proven impossible** on 40 × 115 mm. Explain: “The second cloth has less area than the panels need, even before the guard and gap.” No review action should exist for the narrow sample.
5. Tap **Review Wide sample for demo approval**, then **Refuse demo approval**. Show nothing was approved. Go back, open the same review, and choose **Approve demo only**. End on **No cutting authorization was created.** Say: “This is a rehearsal, not permission to cut.”
6. Keep uncertainty honest: “This artifact demonstrates verified layout reasoning on invented geometry. Real cloth measurement, AI acceleration, and physical accuracy are not demonstrated here.” Budget exhaustion and unexpected solve failure are tested in the repo, not necessarily a button in the APK.

## Tonight, in parallel

- **Melvin, team lead:** confirm the portal requirements and the precise deadline/time zone. Upload the exact tested APK to an approved location, test the signed-out actual download, confirm reviewer access to the private repository, and submit the five links himself. Do not use an Actions artifact link as the public APK URL.
- **Android/recording owner:** run the checklist above on the exact file, keep timestamps/device/SHA, record the demo, and report pass/fail honestly. Use a second person to verify the link and download.
- **Deck/team video owner:** from the [Round 2 handoff](10-round2-handoff.md) use the five links, 60–120 second all-three team video, 35/20/20/15/10 rubric and honest prototype limits. Use actual screenshots and tests only, label business assumptions and never invent savings or traction.
- **Layout/vision owners:** #179 background solver, #180 gate/strip planning, #181 still audit are separate scopes. Keep them out of the submission recording unless verified and deliberately integrated. #16/#23 stay open; no paper/field evidence has been added.
