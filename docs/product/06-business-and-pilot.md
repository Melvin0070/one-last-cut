# Business, pricing and pilot

Status: draft v1, 17 Dec 2026. Evidence: [R5](../research/R5-market-business.md), [R6](../research/R6-competitive-prior-art.md). No tailor has been interviewed yet, so every willingness-to-pay figure here is an assumption until the interviews in [the field kit](../plans/06-field-kit-and-interviews.md) are done.

## Position in one line

A last-cut insurance check for cloth that cannot be replaced: the phone says whether the order fits before the first cut, and the customer approves any join before it exists.

We sell the **approval record**, not the layout maths. The check is free.

## Who buys first

| Rank | Segment | Why | What they pay for |
|---|---|---|---|
| 1 | Design and upcycling boutiques working on heirloom and customer-supplied cloth | One spoiled order costs the most; owners use Instagram and WhatsApp; reachable by hand in each metro | The signed approval and the order record |
| 2 | Bridal and blouse specialists | Expensive cloth, wedding-season volume, disputes are public | Same, plus the customer-facing preview |
| 3 | Online tailoring services | They hold cloth and measurements away from the customer, so remote approval is natural | Approval by WhatsApp |
| Channel | Tailoring schools and silai schools | Customer-cloth layout is the training exercise; one partner reaches thousands of learners | Free tier; a training licence later |
| Free tier only | Neighbourhood tailors | Median self-employed tailor earns about Rs 6,000 a month (PLFS via Data For India, 2025) | Nothing; they are reach, not revenue |

## Market, stated honestly

- About 11 million custom tailors in India, 71% women, about 8 in 10 self-employed (PLFS 2025 via Data For India, page read).
- No credible rupee figure exists for custom tailoring, shop counts or the bridal share. We quote none.
- Tailoring-record apps on Google Play top out at 50K+ installs; none checks whether cloth fits (Play pages read 17 Dec 2026).
- As a stand-alone subscription this is a small business: an assumed 8,000 to 15,000 addressable boutiques at Rs 3,000 a year is about Rs 3 crore a year. It grows only through a channel (sewing-machine brands, sari retailers, training chains) or a wider product. The deck should say this before a judge does.

## Model and price (assumptions to test)

| Tier | Price | Contents |
|---|---|---|
| Free | Rs 0 | Cloth check before the first cut, option board, the customer's approval tap, marking instructions, yardage advisor |
| Approval Pack | Rs 299 a month or Rs 2,999 a year per shop | The record of the approval: shareable approval card, tamper-evident PDF, approval by a customer who is not in the shop, order archive and monthly export |
| Pay per order | Rs 49 per approved order | For shops under about 8 customer-cloth orders a month |
| Lifetime (to test) | Rs 2,999 once | HideNest sells this way; some shop owners dislike subscriptions |

Anchor: one disputed order costs Rs 7,000 to Rs 32,000 in reported consumer-commission awards. Rs 2,999 a year is insurance against one of them. Sell through UPI links outside the app during the pilot.

No server cost in the core product: everything stays on the phone.

## Go-to-market, 12 months

| Months | Goal | Actions |
|---|---|---|
| 0–1 | 10 interviews, 3-shop pilot | The six interview questions; Instagram messages to upcycling boutiques in Bengaluru, Mumbai, Delhi |
| 2–3 | 20 free shops, English and Hindi | A WhatsApp group of pilot shops; a 60-second reel of the approval moment |
| 4–6 | 40 paying shops | Annual plan by UPI link; referrals; boutique-owner communities |
| 7–9 | One channel pilot | A silai-school operator, an online tailoring service or a sari retailer |
| 10–12 | 150 paying shops, or stop | Marathi and Telugu; wedding-season campaign; decide channel deal or stand-alone |

Gates: 40 paying shops by month 6, 150 by month 12. Miss either and the boutique subscription stops.

## Pilot: two weeks, two or three boutiques

Every customer-cloth order goes through the check before the first cut. Every chosen option gets the customer's approval, with or without a join.

| Metric | Target |
|---|---|
| Share of eligible orders checked | 80% |
| Time added per order | Under 5 minutes |
| Wrong fits (a layout that did not fit the real cloth) | 0 |
| Wrong refusals | Recorded, no target yet |
| Joins proposed, and share approved on screen | Recorded |
| Approval cards shared on WhatsApp | Recorded |
| Would pay Rs 299 a month (asked at the end of week 2) | Yes from 2 of 3 shops |

**Stop if** fewer than two shops use it on half their eligible orders, or a shop says the approval does not change how it deals with customers, or one wrong fit would have ruined cloth. Then re-position as a free training tool or stop.

## What we must not claim

| Do not say | Because |
|---|---|
| First phone app to lay out around defects | HideNest does this for leather on iPhone |
| First to match print repeat | Lectra Valia and Gerber AutoMatch do it in factories |
| Pieces from measurements is new | Smart Tailor drafts blouses from measurements on iOS |
| Saves X% of fabric | We have no real-cloth measurement |
| The approval is legally valid | Say "supports your case". Electronic records need a certificate under BSA 2023 s.63; we give no legal outcome |
| No competitor on Android | True by absence only; it is timing, not a moat |

What we can say: no product we found combines woven-cloth rules, a customer-approved join and a re-check after every cut, on a phone. About 60 lookups across two reviews; absence of evidence, stated as such.

## Compliance (general information, not legal advice)

- The shop is the data fiduciary for its customers' measurements and photos. The DPDP personal-use exclusion likely does not cover a business. Main obligations apply from about May 2027. Whether an on-device-only app maker is itself a fiduciary is unsettled; get counsel before a public launch.
- Design consequences, already adopted in [privacy and security](../architecture/08-privacy-security.md): no cloud copy, no analytics on photos, user-initiated export only, delete-all, no account.
- The approval card carries a consent line the shop shows the customer, a timestamp and a hash of the photo and plan.
- Google Play: camera permission asked in context with a manual path if refused; photo picker instead of broad gallery access; privacy policy and an accurate Data safety form.

## Open questions

1. Can the team reach three boutiques or tailors this week?
2. Does the deck show Rs 299, or only "free check, paid approvals"? Recommendation: show the price and label it untested.
3. NoolTech and Tailo360 prices need someone to install the apps.
4. Replace the weak 111K boutique-listing figure with a hand count in one city.
