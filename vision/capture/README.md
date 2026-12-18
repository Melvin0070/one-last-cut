# Table survey (T-402)

`TableSurveyScreen` checks the tape and print-bar readings and hands a solved but unsaved draft to its host. `solveSurvey` is also usable independently. A refusal never produces a draft. If the optional readings point to one wrong measurement, they only inform the retry: the fit with that measurement omitted is never accepted as a survey.

In addition to the specified 1.0 mm RMS limit, the prototype refuses any individual residual above 1.0 mm. This provisional threshold prevents RMS averaging from masking an individually inconsistent reading. It does not bound centre error or detect all bad readings, especially if several errors agree with one another. With eleven readings the app names a group, not a specific bad reading. The threshold needs architecture-owner and field validation.

`saveSurvey` requires an accepted anchor bound to that exact draft and an insert-only `SurveyStore`. It passes the original readings, solved centres in micrometres, fit residuals, and anchor evidence to the store. The store test uses a recording adapter, not Room.

Before the anchor we refuse centres closer than 120 mm, because their black-border squares overlap regardless of rotation. Before writing, we check positive separation of the actual 120 mm rotated squares using the stored centres. These checks do not replace the anchor's physical print and image audit.

Still required to close #33:

- App navigation to the survey and replacement of `Canned.survey` with the current table's saved survey.
- A real gated three-still anchor capture and audit that derives tag rotations without re-estimating centres.
- The immutable `orders` Room row and active-table selection from architecture §06.2.3, plus an agreed rotation handoff to rectification (the shared `TableSurvey` does not carry rotations).
- Phone validation with a real kit and tape. JVM tests use synthetic geometry and do not establish measurement accuracy.
