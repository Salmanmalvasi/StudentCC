# StudentCC: attendance, OD and planning integration report

**Prepared:** 25 November 2026. **Status:** implementation recommendations following the OD and login fixes. **Audience:** product owner and Android implementation team.

## Implementation addendum — 26 November 2026

This report remains the pre-implementation audit baseline. The current local, uncommitted change set now implements the staged attendance and planning architecture described below; statements in the original report that the planner work is only recommended or that no device was connected describe the earlier audit, not the present worktree.

### Delivered in the current change set

- One immutable, account-and-semester-scoped academic snapshot supplies attendance, timetable, calendar, forecast and widget consumers.
- Explicit course, slot and backend component identities replace ambiguous integer lookups. Theory and lab components remain separate even when they share a course code.
- One counts-based attendance engine handles exact thresholds, recovery, schedule-bounded absence capacity, cumulative plans, unknown evidence and the report's `30/40 + 10 remaining − 5 absences = 35/50 = 70%` case.
- One dated-session resolver handles holidays, make-up timetables, user overrides, posted sessions and known or estimated teaching-end dates.
- The former Skip Advisor and Attendance Calculator routes open one planner with Dates and Classes modes. Saved plans are local scenarios scoped to the active account and semester; saving, editing, cancelling or deleting a plan cannot update official attendance rows.
- Attendance overview, course detail, Today, Calendar, reminders and widgets use the shared snapshot/resolver. The primary destinations are Today, Academics, Calendar and Profile; marks and GPA remain available inside Academics/Progress.
- Official OD remains an independent VTOP-reported allowance and approvals dataset. It is displayed beside planning where useful but is never added to an attendance numerator.
- Snapshot publication validates the current account and semester, coalesces Room/preference invalidations, publishes its first state without debounce starvation, routes manual and periodic refreshes through one latest-only stream, and retries transient reads with capped backoff.

### Verification and handoff artifacts

- The canonical sequential run in `/private/tmp/studentcc-final-delivery-check.log` completed the full JVM suite, debug assembly, five Pixel 9 Pro API 35 instrumentation tests and signed QA assembly with `BUILD SUCCESSFUL`. The retained device result recorded five tests, zero failures, zero errors and zero skips.
- Release minification completed successfully in `/private/tmp/studentcc-release-planning-check.log`. It did not package a new current release APK.
- The subsequent lifecycle hardening adds deterministic JVM coverage for first-state invalidation handling, preference clears and capped retry timing, plus a connected regression that retains the planner ViewModel while reseeding an exact new account/semester generation. Fresh isolated Java compilation succeeded for the updated repository, ViewModel, JVM tests and instrumentation test; the focused planning and local-plan suite passed **43/43** tests. The new connected case is compile-verified and remains listed below for execution on the next available emulator/device.
- Baseline artifacts from the canonical sequential run are [app-debug.apk](../app/build/outputs/apk/debug/app-debug.apk), [app-qa.apk](../app/build/outputs/apk/qa/app-qa.apk) and [app-debug-androidTest.apk](../app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk). The QA APK is application ID `tk.therealsuji.vtopchennai`, version code `22`, version `1.7.0`, and verifies with the existing StudentCC RSA certificate using APK Signature Scheme v2. These APKs predate the final observation-stream hardening above; rebuild them before distribution so the packaged code matches the latest compile-verified source.
- Accessibility captures are [Academics at 200% text](planning-screenshots/academics-200.png), [Planner at 200% text](planning-screenshots/planner-200.png) and [Save plan at 200% text](planning-screenshots/save-plan-200.png).

Remaining release checks are a real student-account login/OD walkthrough, execution of the newly added hidden-planner reseed instrumentation case on a connected device, an in-place signed upgrade from the public build, and automated Room migration/retention coverage. These checks do not change the rule that official attendance is portal-owned and local plans are non-destructive.

## 1. Recommended direction

Connect attendance, the skip advisor, absence simulation, semester forecasts, timetable, calendar and widgets through one shared academic snapshot and one calculation engine. Store planned absences separately from VTOP records. Keep VTOP's administrative OD allowance count as its own authoritative dataset.

The immediate priority is correctness. A simplified interface will still give unreliable advice if it looks up the wrong course, treats theory and lab as one component, or counts an absence differently between preview and application. The current code contains each of these risks. The recommended rollout repairs those contracts before replacing screens.

This report identifies code facts, inferred consequences and proposed changes separately. It does not assert that an affected student's account was reproduced, or that a redesigned interface has been tested with students.

## 2. What is completed in the current local changes

### Official OD integration

The endpoint confirmed by the owner is [searchStudentOdDetails](https://vtopcc.vit.ac.in/vtop/searchStudentOdDetails). The supplied `Details` fragment contains 13 approval rows and **Total Count: 39**. Its explanation states that sectional holidays and placement activities are excluded and that counting is independent of faculty attendance posting. These are important distinctions: neither the number of rows nor their durations produces the allowance count. [P1]

OD runs as an independent authenticated sign-in step after semester selection, before timetable or detailed attendance. Native sign-in waits for OD or automatically completes the portal sign-in when its cookies are insufficient. Home and the OD sheet recover missing/stale data automatically, share pending requests, and observe saved changes; fresh openings do not issue another request.

The app now parses that count and preserves each entry's type, reason, basis, date range, time range and remarks. The Home `/40` tile opens an OD details sheet. Count and reasons are saved as one account/semester snapshot, with a sync timestamp. Missing or invalid responses retain the previous result; an account with no snapshot displays `--/40`, not an invented zero. The existing `/40` denominator is a product convention; the supplied fragment reports the numerator but does not itself establish the allowance limit. [C1–C4]

The weighted OD counter and automatic creation of estimated OD attendance rows have been removed. Sync also removes rows carrying the old, exact synthetic-OD marker. Real per-class OD statuses remain attendance evidence: an administrative allowance tally and course attendance are different datasets. [C4]

### Error 104 login handling

Error 104 belongs to CAPTCHA-type detection before password submission. The supplied screenshot shows a null JSON conversion. The old detector called jQuery without checking that it was loaded; login could resume cookies after explicit logout; cookie clearing started asynchronously while the next page loaded immediately. Those are confirmed code defects and plausible contributors to the reported re-login failure, rather than proof that a student's new password is incorrect. [P2, C5]

Current changes inspect the login DOM safely, wait for page/challenge readiness, recover once with a clean page, wait for cookie removal before navigation, and resume a portal session only for a previously signed-in account. A pre-login `JSESSIONID` no longer overrides a login rejection. Passwords are preserved literally and inserted into JavaScript using JSON quoting, which handles quotes, backslashes and Unicode. [C5]

### Verification scope

- The owner's supplied OD fragment parsed as count **39** with **13** approval entries.
- JavaScript checks covered image and Google challenges, missing forms, delayed images and absent jQuery.
- The current automated suite has **367 tests**, with zero failures or errors; a debug APK builds successfully.
- No Android device was connected during this audit. Device testing of login, OD scrolling and the final APK remains a release verification step.
- The owner's Request URL confirms the OD action; this report does not claim a fresh authenticated OD download against the reported student's account.

## 3. Findings that should drive the next implementation

| Priority | Confirmed code fact | Consequence | Recommended repair |
|---|---|---|---|
| P0 | `CoursesDao.getCourse(int)` queries `slots.id`, but several engine callers pass `Attendance.courseId`. [C6, C7] | A course can be associated with a different slot/course, or not found. Numerical IDs occasionally coinciding can hide this defect. | Introduce explicit `getCourseById` and `getCourseBySlotId` contracts; preload ID maps for calculations. |
| P0 | The date-range calculator's Apply action updates the actual `attendance` table, passing a slot ID to a course-ID lookup and suppressing errors. [C8] | Hypothetical absences can alter real local records; a successful-looking result may reflect a wrong/no-op update. Widgets and other screens then read the altered snapshot. | Replace Apply with Save plan. Store scenarios independently; VTOP alone updates official attendance. |
| P0 | Lab preview increments by two while its application map increments by one for the same timetable row. [C8] | The preview and applied impact disagree. A timetable already containing two lab periods can be multiplied twice. | Define attendance units on scheduled sessions and use the same unit count in every calculation and view. |
| P1 | Future counts, lab flags and subject impacts are keyed by course code. [C7, C8] | Theory and lab components sharing an E-course code can overwrite or combine each other's data. | Key academic components by account, semester and backend course/component identity. Course code is a display/search field. |
| P1 | Single-skip recovery adds all remaining classes after already adding the skipped classes to the denominator. [C8] | A class included in the remaining schedule can be counted twice, overstating recovery. | Remove selected absences from the attendable remainder, then replay the future schedule. |
| P1 | The target calculator reports an algebraic skip allowance without limiting it to actual remaining sessions. [C8] | It can suggest absences that cannot exist before semester end. The ALL option also does not establish that every course stays eligible. | Bound advice by the schedule and enforce component-level requirements. |
| P1 | Semester-end discovery ignores past LID dates and falls back to 16 weeks from today; lab closure can be inferred as seven days before LID. [C7] | A finished semester or missing calendar can produce an optimistic forecast or an unsupported lab-lock statement. | Preserve active-semester end dates, including past dates. Mark uncertain schedules as estimates and verify each component's teaching end. |
| P1 | Missing per-course attendance can be skipped while `allSubjectsSafe` remains true. [C7] | Missing evidence may still yield a safe day recommendation. | Use an Unknown result that blocks an eligibility assurance. |
| P1 | Custom thresholds coexist with fixed 75/85 labels and decisions in UI/model code. [C8, C9] | The displayed checkmark can contradict the threshold selected by the user. | Centralize academic requirements and personal buffer targets; render the same policy used by the engine. |
| P2 | Forecast, day recommendations and date-range simulation implement different calendar rules. Home has separate working-day overrides. [C7–C10] | A make-up Saturday, holiday or timetable substitution can appear differently across screens. | One dated-session resolver should serve all planners, timetable views and reminders. |
| P2 | Calculations repeatedly perform DAO calls inside course/day loops, and some calendar reads block from UI-triggered methods. [C7, C8] | Extra queries and inconsistent snapshots can cause latency or mixed results while a sync is completing. | Load one immutable snapshot off the main thread; calculate in memory. |

**Do not treat these recommendations as already implemented.** The current work fixes OD and login handling. The existing planner calculations are the subject of this report.

## 4. Data contracts to establish

| Dataset | Authority | Identity | Permitted changes |
|---|---|---|---|
| Course attendance totals | VTOP attendance summary | Account + semester + course component | Refresh from the portal; preserve last valid snapshot on failure. |
| Daily attendance | VTOP detailed attendance | Component + dated session/slot | Refresh genuine Present/Absent/OD records; preserve their provenance. |
| OD allowance and approvals | `searchStudentOdDetails` | Account + selected semester | Replace count and approvals together from a valid response. |
| Future scheduled sessions | Timetable + academic calendar + explicit overrides | Component + local date + slot/session | Resolve substitutions, holidays, cancellations and teaching-end boundaries. |
| Planned absence scenario | Student's local choice | Account + semester + scenario ID | Save, edit, cancel or delete the plan without changing VTOP attendance. |
| Policy | Verified campus/program policy, plus explicit user preferences | Scope + rule version + provenance | Separate eligibility requirements from a personal attendance buffer. |
| Class statistics | Existing StudentCC/UniCC pools | Existing class/semester/assessment scope | Continue existing calculations and sharing gate. |

Use distinct ID types or explicit naming: `CourseId`, `SlotId`, `BackendCourseId`, `VtopClassId`. Do not overload an unlabelled integer. Preserve separate course components even if they share a title or course code.

Each snapshot should expose `accountKey`, `semesterId`, `generation`, per-dataset timestamps, source, completeness and data errors. A late response must not be published into a different account or semester. Existing freshness settings already distinguish datasets, but planner results need to carry the snapshot they were calculated from. [C11]

## 5. Shared architecture

```mermaid
flowchart TD
    VA["VTOP attendance, courses, marks"] --> SY["Sync and validated ingestion"]
    VO["VTOP OD total and approvals"] --> OR["Official OD repository"]
    SY --> AR["Academic snapshot in Room"]
    OR --> OS["Account and semester OD snapshot"]
    TT["Timetable"] --> SR["Dated-session resolver"]
    AC["Academic calendar"] --> SR
    OV["Explicit day and class overrides"] --> SR
    AR --> EN["Shared attendance engine"]
    SR --> EN
    PO["Verified policy and personal target"] --> EN
    PS["Saved local plans"] --> EN
    EN --> VM["Screen state holders"]
    AR --> VM
    OS --> VM
    VM --> UI["Today, attendance, planner, calendar, widgets"]
    AR --> MK["Marks and progress screens"]
    CS["Existing statistics pools and sharing gate"] --> MK
```

This is a proposed application structure. Keep Java, Room, RxJava and the current Android Views stack. Introduce repositories, pure domain calculations and ViewModels/state holders incrementally; a framework rewrite is not needed to connect the product. Android's Views architecture guidance supports repositories and unidirectional UI state. Its offline-first guidance supports a local data source for reliable reads. [E1, E2]

Suggested responsibilities:

- `AcademicRepository`: loads the active immutable snapshot and publishes completed generations.
- `ScheduleRepository`: resolves future dated sessions from all schedule inputs.
- `OfficialOdRepository`: owns the reported allowance and approval details, with no counting formula.
- `AttendancePolicyRepository`: provides applicable requirements, user buffer and rule provenance.
- `PlanRepository`: owns scenarios and their baseline generation.
- `AttendanceEngine`: returns percentages, eligibility risks, required attendance and achievable outcomes.
- `AttendanceViewModel` / `PlannerViewModel`: translate the same results into UI state; views send actions and render results.

The allowance count should be displayed next to attendance planning where useful, but it must not be added to an attendance numerator. The current approvals table does not supply a reliable mapping of each row to a counted course session. Any future OD forecasting must match approvals to dated sessions and label proposed coverage separately from posted attendance.

## 6. Calculation specification

For one course component, let `A` be attended units, `T` conducted units, `R` remaining scheduled units, `s` selected absent units and `p` the target fraction.

- Current percentage: `100 × A / T`, with Unknown when `T = 0` and no established data.
- Immediate impact of `s` absences: `100 × A / (T + s)`.
- Consecutive attendance needed for `0 < p < 1`: `max(0, ceil((pT − A) / (1 − p)))`.
- Algebraic absence capacity: `max(0, floor(A / p − T))`; restrict it to available eligible sessions.
- Maximum final percentage after selecting absences from the remaining schedule: `100 × (A + R − s) / (T + R)`, for `0 ≤ s ≤ R`.

Example: with `A=30`, `T=40`, `R=10` and `s=5`, final best attendance is `35/50 = 70%`. The current single-skip recovery expression yields `40/55 = 72.73%`, because it attends the full remainder after adding the selected absences again. This is a demonstrable formula issue, not a visual preference. [C8]

Calculate from integer counts and compare targets before rounding display percentages. A displayed `75.0%` must not conceal a value below a required 75%. Define explicit behavior for targets 0 and 100, non-finite inputs, empty courses and stale data.

Replay multi-day plans cumulatively. Two individually safe suggestions can be unsafe together: `90/100` remains above 85% after one three-unit absence day (`90/103`), but two such days produce `90/106`, below 85%. A saved scenario needs the combined result, not a collection of independent green cards.

When policy requires every course to remain eligible, an overall percentage cannot replace the per-component checks. Keep any overall preference as an additional buffer. Do not automatically infer an attendance exemption from a 9+ CGPA flag: confirm current VIT rules, scope and exceptions before encoding such a policy.

## 7. Calendar and forecast behavior

Build `ScheduledSession` objects with a course component, local date, start/end time, attendance units, source and certainty. Preserve both the actual date and the timetable day being followed for make-up days.

Apply these inputs consistently:

1. Active semester and component-specific teaching-end dates.
2. Official holidays, instructional dates, exam/lab calendar and cancellations.
3. Explicit dated timetable substitutions or make-up classes.
4. User overrides, visibly identified as overrides.
5. Current time and already-posted attendance, so today's completed sessions are not simulated again.

Use date values for calendar decisions and an explicit campus time zone for session times. Material date-picker selections and local `Calendar` values should be normalized at the boundary. Add tests for users travelling across time zones; do not infer an observed India date-shift defect solely from fields named `Utc`.

When the calendar is unavailable, either require a chosen teaching-end date or return an estimate with the assumption stated. A missing calendar must not silently become a confident 16-week forecast. When LID is past, remaining sessions should be zero for that semester, rather than selecting a later semester's date.

## 8. Connect the product through actions

| Starting point | Action | Shared result |
|---|---|---|
| Today's next class | Open course | Same attendance counts, target and history as the Attendance list. |
| Course attendance row | Plan absence | Planner preselected to that component and baseline snapshot. |
| Calendar dates | Select absence range | The same dated-session resolver and cumulative planner result. |
| OD `/40` tile | Inspect approvals | The official count, reasons, ranges and sync time. |
| Saved plan | View impact | Per-course risks, combined impact and assumptions; official records remain untouched. |
| Course detail | Open marks/statistics | Existing class and semester identity, with existing sharing access checks. |
| Widgets | Show current totals and next class | Official snapshot only; planned absences can be indicated separately. |
| Sync completes | Re-evaluate plans | Identify changed baselines and recalculate, with a visible update notice. |

Saving a plan should not schedule notifications automatically. An explicit reminder option can attach local notifications or calendar events to that plan. A later VTOP sync can reconcile observations with the plan, but should never silently classify a planned absence as an actual absence.

## 9. Implementation order and acceptance criteria

| Stage | Work | Exit condition |
|---|---|---|
| 1 — identity and authoritative data | Explicit ID contracts; consistent account/semester/generation; isolate plan persistence. | No planner action changes attendance rows; course/slot mismatch tests pass. |
| 2 — calculation engine | Component identity, units, threshold policy, cumulative plans and recovery mathematics. | All screens return the same counts/results for the same scenario; missing evidence returns Unknown. |
| 3 — schedule resolver | Dated timetable, holidays, make-up days, current-time boundaries and teaching-end provenance. | Date-range and forecast tests use identical scheduled sessions. |
| 4 — connected state | Shared ViewModels and navigation arguments; re-evaluate on sync and semester change. | Today, planner, calendar and widgets agree after refresh and process recreation. |
| 5 — simpler UI | Apply the companion UI report using the verified state contracts. | Key tasks have a short, consistent path; font scaling, TalkBack and navigation checks pass. |
| 6 — rollout | Signed upgrade testing, migration tests, representative student validation. | Same signing key/application ID; upgraded accounts retain their identity and official data. |

Required regression cases include: theory/lab sharing a code; different slot and course IDs; a two-period lab; 74.99%/75% boundaries; zero totals; 100% target; targets with no remaining classes; two safe-looking days that are unsafe together; missing/partial calendar; past LID; make-up Saturday; stale snapshots; delayed old-account callbacks; process recreation; and new-password login with quotes/backslashes.

The UI and math redesign should remain a subsequent change set. Do not combine a large navigation rewrite with unrepaired attendance identity and calculation semantics.

## 10. Sources and evidence

### Owner-provided evidence

- **P1:** [Pasted OD Details fragment](</Users/salman_malvasi/.codex/attachments/a86f31bd-0f3f-4aa1-ad8e-b8407c4d01fa/Pasted text.txt>), plus the owner-confirmed endpoint URL above. The report uses its count and field structure, rather than copying private approval remarks into examples.
- **P2:** [Reported Error 104 screenshot](</Users/salman_malvasi/Downloads/WhatsApp Image 2026-11-25 at 18.01.12.jpeg>). It establishes the visible error, not the affected device's complete execution trace.

### Local implementation and audit evidence

- **C1:** [OfficialOdParser.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/sync/OfficialOdParser.java).
- **C2:** [OfficialOdStore.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/helpers/OfficialOdStore.java) and [OfficialOdRepository.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/helpers/OfficialOdRepository.java).
- **C3:** [OfficialOdDialogFragment.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/fragments/dialogs/OfficialOdDialogFragment.java).
- **C4:** [VTOPService.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/services/VTOPService.java) and [AttendanceRecordDao.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/interfaces/AttendanceRecordDao.java).
- **C5:** [VTOPLoginPage.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/sync/VTOPLoginPage.java), VTOPService login flow, and [LoginActivity.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/activities/LoginActivity.java).
- **C6:** [CoursesDao.java:31](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/interfaces/CoursesDao.java:31).
- **C7:** [SkipAdvisorEngine.java:345](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/helpers/SkipAdvisorEngine.java:345), with course-code grouping at 692 and fallback end-date logic at 537.
- **C8:** [AttendanceCalculatorFragment.java:593](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/fragments/AttendanceCalculatorFragment.java:593), lab preview/application at 1119, and actual-table writes at 1263.
- **C9:** [SkipAdvisorFragment.java:414](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/fragments/SkipAdvisorFragment.java:414) and [SkipRecommendation.java:92](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/models/SkipRecommendation.java:92).
- **C10:** [HomeFragment.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/fragments/HomeFragment.java), including existing weekly overrides and separate threshold hint logic.
- **C11:** [DataFreshnessManager.java:48](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/sync/DataFreshnessManager.java:48) and [StagedSyncData.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/sync/StagedSyncData.java).
- **C12:** [OfficialOdParserTest.java](/Volumes/SalluSSD/StudentCC-main/app/src/test/java/com/salmanmalvasi/studentcc/sync/OfficialOdParserTest.java) and [VTOPLoginPageTest.java](/Volumes/SalluSSD/StudentCC-main/app/src/test/java/com/salmanmalvasi/studentcc/sync/VTOPLoginPageTest.java), plus [OfficialOdAutoSyncTest.java](/Volumes/SalluSSD/StudentCC-main/app/src/test/java/com/salmanmalvasi/studentcc/integrations/studentcc/OfficialOdAutoSyncTest.java) covering the real HTTP/parser/store login and automatic-refresh path.

### Public engineering guidance consulted on 25 November 2026

- **E1:** [Android architecture recommendations for Views](https://developer.android.com/topic/architecture/views/recommendations-views).
- **E2:** [Android offline-first architecture](https://developer.android.com/topic/architecture/data-layer/offline-first).

The exact class structure, staged rollout, formulas and product flows in this report are project recommendations derived from the inspected code. Current VIT policy details beyond the supplied OD explanation still require an authoritative campus/program source.
