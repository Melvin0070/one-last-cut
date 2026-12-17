# R6: Competitive intelligence and prior art

Date of research: 17 Dec 2026. Researcher: R6. Method note: the `browse` skill was not used. Pages were read with WebFetch (a small model summarises the page, so details below are "page read via WebFetch", not raw HTML) and discovered with WebSearch. About 40 lookups in total. Tags: [page read] = fetched and summarised; [snippet] = search-result text only; [memory, unverified] = not checked this session.

## Summary

- The narrow claim survives, but the neighbourhood is more crowded than the round-1 notes assumed. HideNest is the closest product: on-device, photo plus measured reference, marked defects, layout candidates, validation messages, one-time Rs 2,999 Pro, iPhone-only, leather goods [page read, https://apps.apple.com/in/app/hidenest-leather-layout/id6810250576].
- Nothing found does any of: a woven-cloth rule set (grain, named-edge border, print repeat across a seam), a customer-approved join, or a re-check from a fresh photo after each cut. This is absence-of-evidence after roughly 40 lookups, not proof.
- Industrial vendors (Lectra, Gerber) already cover grain, motif/plaid matching, defect maps and camera re-registration on factory hardware. Our "novelty" cannot be the rules themselves; it is the rules on a phone, for one-off customer cloth, with a human approving the seam.
- Biggest surprises: (1) HideNest and Sttchr are both 2026 products from tiny solo developers, so the "phone + photo + layout" space is being filled fast by iOS indie apps; (2) Sttchr's newer versions mention a "full cutting layout view" and IntelliSew has "annotations for tracking cut pieces" [page read], so both are drifting toward our territory; (3) IntelliSew ships "AI camera calibration" free in beta [page read]; (4) US 5172326 describes an operator flagging flaws on a camera display and re-nesting templates around them [snippet], so the manual-defect-marking idea is old; (5) Oddment Guild could not be verified at all.
- No Android competitor for any of this was found. Android absence is real but cheap to erase: any of the iOS indies could ship Android.

## Known items re-verified

| Item | What it does | Platform, price, traction | Where it stops short of our claim | Level |
|---|---|---|---|---|
| HideNest: Leather Layout | Photograph flat leather, calibrate to a measured reference, trace usable outline, mark holes/defects, import SVG or dimension patterns, set rotation/gaps/edge margins, layout candidates you can pin, unplaced-piece and validation messages, tiled A4/Letter PDF with 100 mm check bars. Optional AI batch helper needs internet and consent and "does not calculate final cutting geometry". Core flow offline. | iPhone only, iOS 17+, free tier (1 project, 3 patterns), Pro Lifetime Rs 2,999, 12.1 MB, English, no ratings shown, (c) 2026, dev site hidenest.vercel.app, solo developer. | Leather goods, not woven cloth. No grain, border, print-repeat or seam rules found on the page or developer site. No join proposal, no approval record, no re-plan from fresh photo found. Output is a printed paper pattern, not tape-distance marking. No Android mention. | [page read] https://apps.apple.com/in/app/hidenest-leather-layout/id6810250576 ; https://hidenest.vercel.app |
| Sttchr | AR tracing of PDF patterns onto fabric at true size; scan surface, place pieces, trace; size filtering; shop and community. Version notes mention a "full cutting layout view", multi-size projection, lettering, a session rating for how well AR stayed in place. | iPhone/iPad (iOS 18+); free + Pro subscription (about $6.99 to $49.99 price points, 7-day trial); 4.3 from 6 ratings; site shows four stat labels but numbers not captured (round 1 reported 480 makers, 2,158 placements, not re-confirmed). Offline after import. | Places existing patterns; no measurements-to-pieces, no fit check against cloth, no defects, grain, border, repeat or joins in the listing. "Cutting layout view" is undefined on the page; treat as a watch item. No Android found. | [page read] https://sttchr.com/ ; https://apps.apple.com/us/app/sttchr/id6764679595 |
| SewSure | Camera overlay of a pattern on fabric to preview the look. | iPhone only (listing "Only for iPhone"), free with 5 uploads; Plus about $2.99-$4.99/month or $29.99-$49 per year (listing inconsistent); v1.0 dated 12/17/2025; no ratings overview; solo developer. | Visual preview only. No measurement, layout, defects or rules. Not a competitor for the claim. | [page read] https://apps.apple.com/us/app/sewsure-pattern-visualisation/id6748441281 |
| Oddment Guild (Devpost) | Unknown. Devpost returned 403 again; searches for the exact name returned only unrelated game pages. | Unknown. | Cannot assess. Do not cite it as prior art or as non-prior-art. Ask a teammate with a logged-in browser, or drop it from the collision list. | Not verified. [snippet] https://devpost.com/software/oddment-guild (403 on fetch) |
| PatchUp (ACM SCF 2025) | Interactive patchwork design for scrap fabric upcycling. Authors Mei, Que, Leake, Schulz; SCF 2025, Cambridge MA, Nov 2025; DOI 10.1145/3745778.3766667. | Research paper. | Abstract NOT read: ACM returned 403 and Researchr says "Abstract is missing". Title indicates it designs patchwork from scraps (seams are the design material), the opposite of hiding one join in a garment. Related: ScrapReCover (same venue family). | [snippet] https://researchr.org/publication/MeiQLS25 ; https://api.crossref.org/works/10.1145%2F3745778.3766667 |
| Fabricaide (CHI 2021) | Live feedback on how parts sit on material sheets and how much material a design uses; flags designs that cannot be made from available material; custom packing at interactive speed; MIT; source on GitHub; open-access. | Research tool for laser cutters and 2D machines. | Rigid sheet material, no grain or print rules, no phone, no seam approval, no re-plan after a cut by camera. Conceptually the closest academic precedent for "does it still fit the stock I have". Round-1 citation DOI may differ; the search result gave 10.1145/3411764.3445345. | [snippet] https://hcie.csail.mit.edu/research/fabricaide/fabricaide.html ; https://news.mit.edu/2021/less-wasteful-laser-cutting-fabricaide-0217 |
| PacCAM (UIST 2013) | Computer vision captures the source material's shape; interactive 2D packing with rigid-body simulation and snapping; user study shows faster layouts than drafting tools. Authors Saakes, Cambazard, Mitani, Igarashi. | Research prototype; Hackaday noted it was a paper, not downloadable. | Material capture plus packing is the 2013 version of the same loop. No fabric rules, no approval, not a phone. | [snippet] https://www.jst.go.jp/erato/igarashi/en/projects/PacCAM/index.html ; https://hackaday.com/2013/10/14/paccam-interactive-2d-part-packing |
| Rags2Riches | SIGGRAPH 2025. Reuses a source garment's seams and hems to make a target garment; panels as polyominoes slid over the source; assignment problem balancing deformation vs seam/hem reuse; outputs placement and 3D garment. | Research. | Garment-to-garment reuse, not flat customer cloth. Defects and grain not mentioned on the page. Good reference for "reuse existing seams". | [page read] https://anranqi.github.io/Rags2riches.github.io/ |
| Lectra Versalis | Hide scanning with up to five defect grades, digital defect map, automatic nesting (up to 10% saving vs manual per vendor), Digital Marking add-on; all-in-one cutting line, up to 20 hides/hour. Furniture leather customers. | Factory hardware, price on request. | Factory, leather, no phone, no customer approval. Establishes that defect-aware nesting with re-registration is mature industrially. | [page read] https://lectra.com/en/products/versalis-furniture |
| Lectra Valia Fashion | Cloud; automates panel digitisation and motif alignment; compares scans to digital references; AI nesting; fabric-need estimates using width, shrinkage, motif repeats. Vendor claims 8-30% saving, up to 30% less waste on motif-heavy styles, 20-40% fewer re-cuts (unnamed customers). Aimed at knit, stretch and unstable wovens. | Cloud B2B, price on request; no mobile mentioned. | Production cutting, not one-off customer cloth; no join proposal; no customer approval. Confirms print-repeat rules are a known commercial feature. | [page read] https://www.lectra.com/en/library/how-valia-fashion-solves-the-material-waste-challenge |
| Gerber AutoMatch | Digital imaging keeps stripes and plaids continuous across cut pieces; camera on the cutter corrects placement error, repeat variation and distortion; furniture 2016, apparel 2017; vendor claims 50% labour cut. Original PDF could not be parsed. | Option on GERBERcutter; industrial. | Matches pattern across pieces on a fixed lay; no defect-driven join, no phone, no approval. Closest industrial analogue to our print-repeat rule. | [snippet] https://www.textileworld.com/textile-world/knitting-apparel/2017/09/gerbers-automatch-for-apparel-reduces-labor-by-50-percent-and-increases-throughput/ ; https://patents.google.com/patent/US5333111 |
| Cricut SnapMat | Photo of material on the cutting mat; reposition designs on the photo; cut. | Cricut machines and app; hardware lock-in. | Mat-bound, hobby shapes, no measurements-to-pieces, no fabric rules, no defect-aware layout. Help page itself returned 403, so details are from search summary. | [snippet] https://help.cricut.com/hc/en-us/articles/360009379934 |
| Brother ScanNCut | Background scan of the mat; drag shapes onto the photographed scrap; cut. Fabric mat or support sheet needed. | ScanNCut machines. | Same as SnapMat: scrap-shaped craft cutting, no garment rules. | [snippet] https://brother-usa.com/blogs/brother-crafts/working-with-fabric |
| US 5258917 | "Method for nesting contours to be cut out of natural leather", Duerkopp, filed 19 Apr 1991. Camera detects defects and contours, grades severity by shade, tolerance regions per contour, simulate arrangements, cut best. Dependent claims cover edge and grain-pattern matching between contours. Google lists it as expired (anticipated 2011; not a legal conclusion). | Patent. | Establishes defect-aware nesting from camera as old, public and free to use. No phone, no seam, no approval. Dependent claims touching grain-pattern matching are also expired. | [page read] https://patents.google.com/patent/US5258917 |

## New finds

| Find | What it is | Platform, price, date | Relevance | Level |
|---|---|---|---|---|
| IntelliSew: Pattern Projector | Projector-sewing app: four-corner calibration, multi-page PDF stitching, line styling, pattern library; Pro adds annotations for tracking cut pieces, thick-fabric adjustment, rotation. "AI camera calibration" free in beta. | iPhone/iPad, iOS 26+, free; Pro $5.99/month or $59.99/year; 4.9 from 16 ratings; English plus Chinese. | Photo calibration prior art on a phone. Tracks cut pieces, but does not re-plan. | [page read] https://apps.apple.com/us/app/-/id6758640987 |
| Pattern Projector (open source web app) | Free browser app that calibrates a projector for PDF patterns; beta. | Web; may run in Android browser (unconfirmed). | The only open-source projector tool; possible borrowable calibration code. | [snippet] https://github-redirect.dependabot.com/Pattern-Projector/pattern-projector |
| Ditto | Projector + mat + phone app; patterns customised on a website, sent to projector; phone photo calibrates. | Hardware; retailer prices about $200-$800; app reviews mixed. | Proves sewists pay for hardware-plus-app; no layout checking. | [snippet] https://joann.com/us/ditto ; https://apps.apple.com/us/app/ditto-patterns/id1671090380 |
| Smart Tailor | Free shop-management app with "Smart Pattern Previews": front, back, sleeve drafts from customer measurements, neck curve, armhole, darts; cloth photo attachments; staff logins; SMS. | iPhone/iPad (iOS 15.6+), English only, subscriptions $0.99-$7.99, Indian seller (Prithvi's PPSoftwares OPC); no ratings overview. | Direct competitor for "pieces from measurements" for Indian tailors, but no fabric layout and no Android found. A likely partner or rival on the measurements side. | [page read] https://apps.apple.com/us/app/id6759192107 |
| Indian tailor-management apps: NoolTech, Tailo360, ezyTailor, TailorMate, Darzee | Order, measurement, payment and delivery apps; several Android; TailorMate covers saree blouse measurements; Darzee lists photo-based measurements. | Android and iOS mix; free/paid. | They own the Indian tailor's phone and the measurement record. None advertise layout or drafting. Integration or import of their measurements is a distribution idea. | [snippet] https://play.google.com/store/apps/details?id=com.nooltech ; https://play.google.com/store/apps/details?id=com.tailo360 ; https://play.google.com/store/apps/details?id=com.ezytailor ; https://apps.apple.com/in/app/tailormate-app-for-tailors/id6736565286 ; https://apps.apple.com/us/app/-/id6450793636 |
| Tailor Body Measurements by DM; Choozr; DigiGen; Abody.ai | AI body measurement from 2-3 photos; DM has a tailor tier; Choozr says tailors can adjust points. | iOS listings; Choozr and DigiGen also target tailors. | Body measurement is solved or being solved by others; we should consume, not build it. | [snippet] https://apps.apple.com/in/app/id1125279242 |
| Tailornova | Browser-based made-to-measure pattern drafting with 3D preview; PDF/DXF export; reported $29-$79/month (third-party, inconsistent). | Web, paid. Site says AI instant pattern design is still in development. | Desktop-class drafting, no cloth layout. | [snippet] https://tailornova.com/technology |
| Valentina, Seamly2D | Open-source desktop pattern drafting from measurements; Valentina 1.1.0 reported June 2026. | Windows/macOS/Linux; no mobile companion found. | Possible open drafting engine or file format reference. Licence not checked. | [snippet] https://en.wikipedia.org/wiki/Valentina_(software) |
| CLO, Browzwear | Not searched this session. | n/a | Expected to be desktop 3D; no mobile layout companion known. | [memory, unverified] |
| QuiltFit, QuiltSandwich, Quiltler 3, Makerly, Quilt Duck | Quilt yardage and cutting-diagram apps; QuiltFit Pro locks cutting layouts behind subscription; Makerly is on Google Play with yardage/border calculators. | Mostly iOS; Makerly Android. | Rectangular piecing only; they show the yardage/layout genre exists on Android. | [snippet] https://play.google.com/store/apps/details?id=com.makerly.app ; https://apps.apple.com/bz/app/id6776541705 |
| Pattarina, Lekala VectAR, MakeristAR | Marker-based AR pattern projection onto fabric. | iOS-focused; Android unconfirmed. | Older AR tracing precedent. | [snippet] https://vr-room.ch/en/2019/09/16/app-pattarina-augmented-reality-macht-naehprojekte-einfacher ; https://www.lekala.co/pages/augmented-reality-sewing-patterns/ |
| SewGrader, DartSide | Pattern-drafting apps on iOS (not opened). | iOS. | More measurement-to-pattern entrants in 2026; confirms crowding. | [snippet] https://apps.apple.com/app/id6761107964 ; https://apps.apple.com/app/id6468904118 |
| Chinese-language search (排料, 裁剪, 瑕疵) | Two searches returned only board nesting (裁板大师), yardage calculators, fabric-sourcing by photo (有布). Industrial vendors not opened. | iOS App Store CN. | No phone cloth-layout app found. Weak negative: two searches, no Chinese app-store or WeChat mini-program deep dive. | [snippet] https://apps.apple.com/cn/app/id6465744401 |
| Sari and blouse visualisers | AI outfit/blouse image generators and photo-suit editors; TCS design platform for weavers. | Web and iOS. | Pictures, not cut plans. Reviewers note blouse fit drift. | [snippet] https://www.deccanherald.com/technology/artificial-intelligence/ai-will-assist-you-in-designing-sarees-help-weavers-produce-them-3907152 |
| Textile IR (arXiv Jan 2026); Cornell reduced-waste RL dissertation (2026); Aalborg offcut work | Research on physics-aware pattern CAD and waste-reducing layout. | Papers. | Academic activity in layout and waste continues; none phone- or approval-based. | [snippet] https://arxiv.org/html/2601.02792v1 |
| Patents: US 5172326 (nested templates over a displayed image of patterned web), US 4905159, US 5975743, US 12263611 (auto-cutting defective portions of patterned fabric), US 8868227 (seam allowance for aligning design elements, user approval loop) | Industrial camera and defect re-layout; one patent loops user review and approval after seam-allowance changes. | Patents. | Operator-flags-flaw-then-renest and seam-allowance-for-pattern-alignment are old. Nothing found on a phone, or on customer approval of a seam. US 12263611 PDF unreadable here (scanned image); its title came from search text. | [snippet] https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/5172326 ; https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/8868227 |

## Feature matrix

Legend: Y = documented; P = partial or unclear; N = not found; ? = unknown; n/a = not applicable. "Not found" means not on the pages read, not proof of absence. One Last Cut (OLC) row is the target design, not a shipped product.

| Product | Photo calibration | Defect marking | Auto cloth segmentation | Pieces from measurements | Grain rule | Border rule | Print-repeat rule | Join proposal | Customer approval record | Re-plan after a cut | Offline | Android | Indian languages | Price |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| OLC (target) | Y (corner markers) | Y | Y (on-device AI) | Y | Y | Y | Y | Y | Y | Y (fresh photo) | Y | Y | Planned | TBD |
| HideNest | Y (measured ref) | Y | P (trace outline; auto unclear) | P (dimensions/SVG) | N | N | N | N | N | N | Y | N | N | Free; Rs 2,999 lifetime |
| Sttchr | P (AR scan) | N | N | N | N | N | N | N | N | N | Y after import | N | N | Free; Pro subscription |
| IntelliSew | Y (4-corner, AI beta) | N | N | N | N | N | N | N | N | N (tracks cut pieces) | ? | N | N | Free; $5.99/mo |
| SewSure | N | N | N | N | N | N | N | N | N | N | ? | N | N | Free; subscription |
| Ditto | Y (phone photo) | N | N | P (website resize) | N | N | N | N | N | N | ? | ? | N | Hardware $200-$800 |
| Pattern Projector (OSS) | Y | N | N | N | N | N | N | N | N | N | ? | P (browser) | N | Free |
| Smart Tailor | N | N | N | Y (blouse drafts) | N | N | N | N | N | N | ? | N | N | Free; $0.99-$7.99 |
| Indian tailor-CRM apps | N | N | N | N | N | N | N | N | N | N | Some (ezyTailor) | Y | Some (unverified) | Free/low |
| Tailornova | N | N | n/a | Y | N | N | N | N | N | N | N | Browser | N | $29-$79/mo (unverified) |
| Valentina / Seamly2D | N | N | n/a | Y | N | N | N | N | N | N | Y (desktop) | N | ? | Free |
| Cricut SnapMat | Y (mat) | P | N | N | N | N | N | N | N | N | ? | Y (app) | ? | Machine + sub |
| Brother ScanNCut | Y (mat) | P | N | N | N | N | N | N | N | N | Y | n/a | ? | Machine |
| Lectra Versalis | Y | Y | Y | n/a | P | P | n/a | N | N | P (re-registers hide) | n/a | N | n/a | Quote |
| Lectra Valia Fashion | Y | P | Y | n/a | Y | ? | Y | N | N | P | N (cloud) | N | n/a | Quote |
| Gerber AutoMatch | Y | N | Y | n/a | Y | ? | Y | N | N | P (camera adjust) | n/a | N | n/a | Quote |
| Fabricaide / PacCAM | P / Y | N / P | N / Y | N | N | N | N | N | N | Y live feedback (sheet stock) | Y | N | N | Research |
| Rags2Riches | n/a | N | n/a | Y (pattern input) | ? | ? | N | N | N | N | n/a | N | N | Research |
| Quilt apps (QuiltFit, Makerly) | N | N | N | Y (rectangles) | N | Y (borders, calculator) | N | N | N | N | Y | Makerly Y | N | Free; sub |

## Defensible wedge and claims to avoid

**Wedge (one sentence):** On an Android phone, offline, a tailor photographs a customer's one-off cloth between corner markers and gets a pre-cut verdict under woven-cloth rules (grain, named-edge border, print repeat across a seam, seam allowance), one hidden join the customer approves when it does not fit, tape-distance marking, and a fresh-photo re-check after every cut.

The defensibility is the combination, applied to irreplaceable cloth where the question is "can this still be finished", not any single element.

| Claim to avoid | Counter-example |
|---|---|
| "First phone app to plan layout around fabric defects" | HideNest does photo, calibrate, mark defects, layout, validate on iPhone offline [page read]. Leather, but a judge will not care. |
| "First to use computer vision to place pieces on cloth" | PacCAM 2013, Fabricaide 2021, Lectra Versalis, US 5258917, US 5172326. |
| "First to handle print repeat or stripe matching" | Lectra Valia Fashion, Gerber AutoMatch, US 4905159 [snippet/page read]. Only "on a phone, for one-off cloth" is open. |
| "First to add seams to rescue a layout" | PatchUp (scrap patchwork, abstract unread), Rags2Riches (seam reuse), US 8868227 (seam allowance for alignment with user approval) [snippet]. Our novelty is one hidden join proposed after a failed fit and approved by the customer. |
| "First to calibrate with a photo" | IntelliSew 4-corner and AI calibration, Ditto phone calibration, HideNest measured reference. |
| "No competitor on Android" as the whole pitch | True today only by absence; HideNest or IntelliSew could port. Use as timing, not moat. |
| "Zero fabric waste", "saves X%" | Vendor numbers (8-30%) are from Lectra marketing for factories; we have only a synthetic grid (4 intact, 10 join, 108 no fit of 122). No real-cloth test. |
| "Measures the body" | AI body-measurement apps exist (DM, Choozr, DigiGen); we take the tailor's own measurements. |
| "Guarantees a fit" | Verification accuracy untested; round-1 reviewer's 24 mm camera / 1 m height arithmetic is unresolved. Say "refuses to draw a layout it cannot verify". |
| "Patent-free" or "nobody has patented this" | Only searched snippets; US 12263611 and others unread. Do not state freedom to operate. |

**Sharper positioning lines**
1. "Not a layout app. A last-cut insurance check: before you cut the family sari, the phone tells you whether the order still exists."
2. "Factories have Lectra. The masterji has chalk. We put the rule book in his pocket, offline, in Android."
3. "It will say 'no fit' before it draws a pretty wrong layout. The join only happens if the customer says yes."

## Ideas worth borrowing

- HideNest: unplaced-piece and validation messages before export; pinning pieces; 100 mm check bars on printed output to prove scale. We can offer a "scale check" on the tailor's own tape or cloth marker.
- HideNest and IntelliSew: lifetime purchase option (Rs 2,999) suits Indian shop owners who dislike subscriptions; price anchors for willingness to pay.
- Sttchr: session rating of "did the pattern stay in place"; useful telemetry for our re-localisation quality. Free Pro for students/teachers is a distribution model for tailoring institutes.
- IntelliSew: annotations for tracking cut pieces; maps onto our after-each-cut state ledger.
- Fabricaide: live "can this still be made from the stock I have" feedback and the stock-inventory framing; PacCAM: rigid-body snapping for manual nudging by the tailor.
- Valia/Gerber: motif-repeat estimation rules from fabric width and repeat; borrow the vocabulary tailors and judges recognise.
- Smart Tailor and Indian tailor CRMs: measurement book and customer SMS. Importing measurements, or sending the join-approval picture by WhatsApp, fits their workflow. (Idea, not verified as feasible.)
- Pattern Projector (OSS) and Valentina/Seamly2D: possible open code or file formats; licences not checked.

**Gaps the landscape suggests (ideas, not findings)**
- A shareable approval card: before/after image of the join and a customer tap or WhatsApp reply; stores a timestamped record. This is the strongest anti-compensation story (Indian consumer cases in round 1) and nobody found has it.
- Optional projector or ceiling-stand output through the projector-sewing ecosystem is a different product; skip for the prototype, mention as a roadmap.
- A "what if" mode: when no fit exists, list which single relaxation (allow join, drop border rule, shorten sleeve by N mm) would produce a fit, so the tailor negotiates with the customer.
- Saree-specific templates: pallu and border as named edges; blouse from old sari with border sleeve trim. Search found no tool doing this.
- Hindi/Tamil/Marathi voice output for the fits / does-not-fit answer, since round-1 notes the screen may be unviewable at 1 m height.

## Judge objections and answers

| Objection | Honest one-line answer |
|---|---|
| "Doesn't HideNest already do this?" | It plans layouts around marked defects on photographed leather on iPhone; it has no woven-cloth rules, no join or approval, no re-check after cuts, and no Android. |
| "Isn't this just Lectra or Gerber?" | They do grain, motif matching and defect re-registration on factory machines for production runs; we do the one-off customer cloth in a tailor's shop on a phone. |
| "Doesn't Sttchr / IntelliSew / Ditto do pattern placement?" | They show a known pattern on cloth for tracing; none checks that the order fits the actual cloth or handles damage. |
| "Cricut SnapMat and ScanNCut photograph fabric already." | They place craft shapes on a mat photo for their own cutter; no garment, no rules, no join. |
| "An experienced tailor does this by eye." | Often true for simple cases; the claim is the hard cases (print repeat, border, a late-found defect) and a recorded customer approval, which a pilot must measure. |
| "Isn't this a patent problem?" | Defect-aware camera nesting dates to 1990 (US 5258917, expired per Google); we did not do a freedom-to-operate search. |
| "Smart Tailor and tailor apps already draft blouses." | They draft from measurements but do not look at the cloth; our piece-drafting is the front end, not the novelty. |
| "AI visualisers already show a blouse from a sari." | They generate pictures; reviewers note fit drift; none outputs cut distances. |
| "Why not a research paper like PatchUp or Rags2Riches?" | Those design with seams or garments as the medium; we use one customer-approved join as a rescue on the original cloth. Their relation needs the PatchUp abstract, which we could not read. |
| "Has the phone verified anything on real cloth?" | No. Only a synthetic grid exists; real-cloth accuracy is the biggest open risk (see R2). |

## What could not be verified

- Oddment Guild: Devpost 403; exact-name searches found nothing. Status unknown.
- PatchUp abstract: ACM 403; Researchr has none. Only bibliographic data and title.
- Fabricaide and PacCAM: read through search-result summaries and project pages, not the PDFs; DOI for Fabricaide differs between sources.
- Gerber AutoMatch brochure PDF parsed as binary; description comes from trade press and a patent snippet. Current price unknown.
- Cricut SnapMat help page 403; Cricut fabric behaviour not confirmed.
- Sttchr traction numbers (the page shows labels without values in my read) and what its "cutting layout view" does.
- US 12263611, US 5172326, US 8868227: search snippets only; claims unread. No Google Patents claim-level search for "customer approval of seam" was possible beyond one query.
- Android availability of Pattarina, VectAR, Pattern Projector (browser), Smart Tailor, TailorMate (said to have Android in a snippet).
- CLO, Browzwear mobile companions: not searched.
- Chinese market: two searches only; no WeChat mini-program, Taobao or Chinese Android store check; Chinese industrial marker vendors not opened.
- Indian-language support in Indian apps; ratings and install counts on Google Play (not shown in fetched pages).
- 2026 launches: found HideNest, IntelliSew, Sttchr (v1.0 May), SewSure v2, Smart Tailor, SewGrader, QuiltFit via App Store pages. Release years are inferred; most listings show no year. A hackathon-specific search found no hackathon project on garment upcycling layout.
- No pages were fetched with the `browse` skill; all reading used WebFetch, which summarises pages and may omit or misstate details. Bot challenges (403) were not bypassed.

## Sources

- https://apps.apple.com/in/app/hidenest-leather-layout/id6810250576 [page read]
- https://hidenest.vercel.app [page read]
- https://sttchr.com/ [page read]
- https://apps.apple.com/us/app/sttchr/id6764679595 [page read]
- https://apps.apple.com/us/app/sewsure-pattern-visualisation/id6748441281 [page read]
- https://apps.apple.com/us/app/-/id6758640987 (IntelliSew) [page read]
- https://apps.apple.com/us/app/id6759192107 (Smart Tailor) [page read]
- https://anranqi.github.io/Rags2riches.github.io/ [page read]
- https://patents.google.com/patent/US5258917 [page read]
- https://lectra.com/en/products/versalis-furniture [page read]
- https://www.lectra.com/en/library/how-valia-fashion-solves-the-material-waste-challenge [page read]
- https://researchr.org/publication/MeiQLS25 ; https://api.crossref.org/works/10.1145%2F3745778.3766667 [snippet]
- https://hcie.csail.mit.edu/research/fabricaide/fabricaide.html ; https://news.mit.edu/2021/less-wasteful-laser-cutting-fabricaide-0217 [snippet]
- https://www.jst.go.jp/erato/igarashi/en/projects/PacCAM/index.html ; https://hackaday.com/2013/10/14/paccam-interactive-2d-part-packing [snippet]
- https://www.textileworld.com/textile-world/knitting-apparel/2017/09/gerbers-automatch-for-apparel-reduces-labor-by-50-percent-and-increases-throughput/ ; https://patents.google.com/patent/US5333111 [snippet]
- https://help.cricut.com/hc/en-us/articles/360009379934 ; https://brother-usa.com/blogs/brother-crafts/working-with-fabric [snippet]
- https://joann.com/us/ditto ; https://apps.apple.com/us/app/ditto-patterns/id1671090380 [snippet]
- https://github-redirect.dependabot.com/Pattern-Projector/pattern-projector [snippet]
- https://play.google.com/store/apps/details?id=com.nooltech ; .../com.tailo360 ; .../com.ezytailor ; https://apps.apple.com/in/app/tailormate-app-for-tailors/id6736565286 ; https://apps.apple.com/us/app/-/id6450793636 [snippet]
- https://apps.apple.com/in/app/id1125279242 ; https://tailornova.com/technology ; https://en.wikipedia.org/wiki/Valentina_(software) [snippet]
- https://image-ppubs.uspto.gov/dirsearch-public/print/downloadPdf/5172326 ; .../8868227 ; .../12263611 [snippet]
- https://arxiv.org/html/2601.02792v1 ; https://apps.apple.com/cn/app/id6465744401 [snippet]
- /Users/melvin/Desktop/iQOO_Builders_Cup_2026/notes/round1-score-sceptic.md ; /Users/melvin/Desktop/iQOO_Builders_Cup_2026/ideas/folder-one-last-cut.md [local]
