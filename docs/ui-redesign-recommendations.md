# StudentCC: simpler UI and connected experience recommendations

**Prepared:** 25 November 2026. **Scope:** proposed information architecture, screen behavior, visual system and implementation priorities. Read alongside the [attendance integration report](/Volumes/SalluSSD/StudentCC-main/docs/attendance-integration-report.md).

## 1. Design direction

Make StudentCC answer three recurring questions quickly: **What is next? What needs my attention? What happens if I change my attendance plan?** Support detailed inspection from those answers rather than showing every calculator and statistic at once.

A high-quality result should feel calm, fast and consistent. Clear data provenance, accurate advice, a stable back stack and accessible controls matter more than adding animations or decorative cards. The existing app already has a useful Material 3 foundation; retain its Android Views stack and theme choices while simplifying the structure. [U1, U2]

These are recommendations rather than a completed redesign. The audit used XML layouts, View code, the supplied OD fragment and a customer error screenshot. No device was connected for a current-screen walkthrough, and no student usability study was conducted. Consequently, proposed sizes, labels and task goals should be validated in a prototype.

## 2. What the current structure makes difficult

| Current evidence | User-facing risk | Design response |
|---|---|---|
| Home exposes separate Skip Advisor and Attendance Calculator shortcuts, alongside faculty, placement, calendar and widget actions. [U1] | Students have to choose a tool before knowing which one answers their question. | One attendance destination with a Plan absence action; move occasional tools into a grouped Campus/More area. |
| The attendance calculator layout has 1,026 lines and displays heatmap, forecast, single-skip simulation, target simulation and a date-range workflow. [U3] | Important actions are spread over a long page with duplicated course/target selection. | A concise attendance overview, course detail and one planner with progressive detail. |
| Navigation currently prioritizes Home, Performance, GPA Calculator, Hostel and Profile. [U2] | A single-purpose calculator has a top-level destination while schedule/planning is reached through shortcuts. | Group academic tasks and make Calendar directly discoverable. |
| Multiple screens show fixed 75/85 labels, emojis, warning badges and differently phrased safety claims. [U3, U4] | The same academic situation can look safe in one place and risky in another. | Render shared outcome states and policy; use words and counts as the primary explanation. |
| Some simulated outcomes write into real attendance data. [U3] | The distinction between planning and actual records becomes hard to understand. | Label plans as local scenarios; Save plan never edits official totals. |
| Some screen colors are fixed hex values despite the existing themes. [U3, U5] | Status contrast and dark-mode appearance can become inconsistent. | Semantic theme roles and shared component styles. |

This is not a proposal to remove capabilities. Faculty information, hostel/mess/laundry, placement, GPA tools, widgets and statistics remain reachable. Their prominence should match usage and student context rather than their implementation as separate fragments.

## 3. Recommended primary navigation

Use four destinations: **Today · Academics · Calendar · Profile**. This is a project recommendation, supported by Android's guidance that primary navigation generally contains three to five peer destinations and that tabs can group sibling content. [D1]

| Destination | Primary job | Connected secondary content |
|---|---|---|
| Today | Next class and immediate attention | Today's timetable, attendance summary, OD tile, upcoming exams, selected campus shortcuts. |
| Academics | Understand and improve academic standing | Attendance, Marks, Progress; GPA tools and existing class statistics are contextual actions. |
| Calendar | Understand dated commitments | Classes, exams, academic dates and saved absence plans. Select dates to enter the same planner. |
| Profile | Account and preferences | Semester, sharing, appearance, notifications and Campus services entry points. |

For hostellers, keep mess and laundry quickly available through a configurable Campus shortcut on Today and a full Campus services page. Do not require a student to hunt through account settings for their daily mess menu. For day scholars, the Today surface can use that space for commute-relevant schedule or exam information. These contextual placements need validation with both groups.

Retain the same destination identities on larger windows; use a navigation rail and list/detail arrangements where suitable. Do not duplicate the entire bottom-navigation structure in a second drawer. Preserve selected semester, course and planner state when switching destinations.

## 4. Screen specifications

### Today

The first screen should show a compact greeting, active semester and sync status. Put the next class directly below it, followed by a short attention summary, two compact attendance/OD tiles and the dated timetable. Upcoming exams and Campus shortcuts can follow. A widget installation prompt should be dismissible and should not repeatedly precede the primary academic task. [U1]

Proposed content sketch, using illustrative values:

```text
Today                                  Sync
Fall semester · Updated 2 min ago

NEXT CLASS
10:00  Database Systems · Theory
A2 · AB3-305                         Open

Attendance                         OD used
1 course needs attention           39/40  ›

Wed 25      Thu 26      Fri 27
10:00  Database Systems
11:00  Mathematics

Upcoming exam                      Campus
Today | Academics | Calendar | Profile
```

The 39/40 example corresponds to the supplied OD count and existing denominator; timetable names/times above are illustrative. Prefer two visible tiles over a carousel that conceals a key metric. Tapping OD opens the reported reasons and exclusions. Tapping attendance opens the same course list used by Academics.

### Academics → Attendance

Display one compact summary and a course list. Default the list to courses needing attention, with All as another filter. Keep the selected semester visible. The primary action is **Plan absence**.

Each course row should contain:

- Course title and component label, such as Theory or Lab.
- Exact counts and a readable percentage.
- A short outcome: Attend 3 more classes, Within your target, or Attendance data unavailable.
- A visible route to history and planning.

Use per-course eligibility checks. An overall 85% should not visually erase a course below its requirement. If the policy is unverified or the data is stale/incomplete, show that state rather than a green Safe badge.

### Course detail

Give a course one consistent detail page shared by timetable, attendance and marks entry points. Start with the component identity and current counts. Below that, provide Attendance history, Assessments and Forecast sections, with a Plan action.

Theory and lab can be related under a course title, but their counts and eligibility remain separate. The UI must not merge components just because they share a course code. Existing StudentCC and UniCC statistics should keep separate labels, contributor counts and assessment bases. Their sharing requirement must stay visible and use the current account's saved choice. [U4]

### One attendance planner

Replace the independent Skip Advisor, single-skip card and date-range calculator with one planner entered from different contexts. There can be two input modes, **Dates** and **Classes**, but they share the selected course scope, target and result.

```text
Plan absence
Course: All courses                     Change
Dates | Classes
27–28 Nov                              Edit
Personal target: 85%                    Edit

RESULT
This plan drops one course below 75%.
Database Systems   78.2% → 73.9%
Mathematics        87.5% → 85.7%

5 scheduled attendance units affected
View sessions · Policy · Assumptions

Edit plan                             Save plan
```

The numbers are illustrative. Save plan stores a local scenario, not absences in VTOP's attendance table. A target control should explain the difference between an academic requirement and a personal buffer. Do not expose the same target in three disconnected places.

Choose the first useful result: affected course, attendance impact and required recovery. Hide algebra and detailed session breakdown under explanatory actions. If the schedule cannot support a reliable estimate, say what is missing and provide a clear next action, such as Sync calendar or Choose teaching-end date.

### OD details

Keep **39/40**, **VTOP reported count**, the exclusion explanation and Last synced visible. List each approval's reason, type/basis, date range, time range and remarks. Placement entries can appear in the approval list even though VTOP excludes them from the allowance count.

Never imply that 13 approvals should equal 13 counted classes, or calculate allowance use from their durations. Refresh should preserve the last valid result on failure. An unknown result should show `--/40`; a reported zero should show `0/40`. The implemented OD sheet now provides this data and lets the full content scroll with the action buttons still reachable. [U6]

### Calendar

Combine dated classes, exams, academic calendar entries and saved plans in one agenda. Use filters instead of several competing calendars. Show official holidays separately from personal plans. A make-up Saturday should describe which timetable day is being followed.

Selecting an absence date/range should open the same planner with that selection. Returning should preserve the date and scroll position. A saved plan is a calendar overlay; it must not change official attendance or become an automatic external calendar event without an explicit user action.

### Marks and Progress

Marks should use the same course/component identity as attendance, so users can move between them without choosing a course again. Keep internal /60 and final /100 comparisons explicit. Preserve separate StudentCC/UniCC pools and existing contribution/aggregation behavior.

Progress can group GPA calculation, cumulative trends and semester analysis. Give the calculator a clear purpose, such as Estimate semester GPA, rather than keeping it as an unrelated top-level tab. Keep actual grades and hypothetical estimates visually distinct.

### Profile and sign-in

Group Profile into Account/semester, Data sharing, Appearance, Notifications and Campus services. Use a visible semester control because it changes data scope throughout the app.

At sign-in, keep form validation, CAPTCHA loading, connection failure and invalid-password rejection separate. Replace a raw `JSONObject` error with an actionable message. A password change should not require deleting app data. The Error 104 fix addresses the known null/readiness and stale-session issues; device reproduction is still needed to confirm an individual student's failure path. [U7]

## 5. Visual system

### Layout and hierarchy

Use a restrained spacing scale based on an 8 dp grid, with 16–20 dp screen margins and consistent gaps between related elements. Android's grids guidance establishes dp/sp and responsive spacing; the exact card margins below are proposed starting values. [D2]

- One dominant heading or primary action per screen.
- Flat lists for repeated courses and sessions; cards for summaries or independently actionable groups.
- One accent treatment for the most important action, rather than outlining every badge and card.
- Consistent component corner radii, such as 16 dp cards and 12 dp smaller surfaces, to validate in the prototype.
- Minimal elevation; rely on spacing and surface color for hierarchy.

### Typography

Start with Android/system typography and a small style set: screen heading around 22–24 sp, key metrics 28–32 sp, body 16 sp and supporting text 12–14 sp. These values are a design proposal, not a claim that every Material component requires them.

Use tabular numerals where possible for attendance counts and percentages. Course titles can wrap; do not truncate away the component type or required action. Android 14 supports font scaling up to 200%; the prototype must remain functional at that maximum, not merely make the text bigger. [D3]

### Color and status

Retain the existing theme selections. Map surfaces, text and actions to Material theme roles, and define shared semantic roles for Within target, Needs attendance and Unknown. Avoid fixed colors in fragment code that bypass the selected theme. [U5]

Use color together with text and/or an icon. Provide sufficient text/background contrast—4.5:1 for smaller text is an appropriate test target—and test the real combinations in every supported theme. [D4]

### Language

| Current style | Recommended style |
|---|---|
| POINT OF NO RETURN | Target cannot be reached before the teaching-end date. |
| Safely bunk 8 classes | You can miss up to 8 scheduled units while meeting the selected target. |
| Lab Attendance Locked, based on a guessed date | No future lab sessions are in the verified schedule; or Lab end date is estimated. |
| Calendar aware | Forecast uses the synced calendar through 25 Nov; assumptions available. |
| Attendance preview applied successfully | Plan saved locally. Official attendance is unchanged. |
| Error 104 with JSON implementation text | VTOP's sign-in challenge did not load. Retry after checking the connection. |

Use emojis sparingly as optional decoration rather than the only signal or most prominent part of an error. A reassurance such as Safe must be earned by complete data and correct policy checks.

## 6. Interaction, accessibility and state

Interactive controls should have at least 48 × 48 dp touch targets, with labels that describe the action. Course rows should expose a coherent TalkBack reading order, and an OD tile should announce its count, source and ability to open details. Avoid redundant content descriptions that repeat visible text. [D4]

Use one vertical scroll owner per screen/sheet where practical. Avoid long fixed-height headers that consume a sheet at large font sizes. Keep primary actions reachable above navigation bars and the keyboard. Honor system gesture insets and make back navigation return to the expected course/date/plan state. Android's edge-to-edge and predictive-back guidance informs those behaviors. [D5, D6]

Prefer lightweight transitions that explain navigation. Do not animate every refreshed course row back from reduced opacity: the current stats adapter runs entrance effects during binding, so repeated updates can feel like the content is restarting. Respect reduced-animation settings. Timing and easing should be validated rather than used as a substitute for responsiveness. [U8]

Every major screen should explicitly handle:

| State | Presentation |
|---|---|
| Initial loading | Stable placeholders only where data is missing; navigation remains usable. |
| Refreshing | Keep existing data; show a small refresh indicator and dataset-specific status. |
| Cached/offline | Show the last valid values with their age. |
| Empty | Explain that the source returned no records, with an appropriate next action. |
| Unknown/incomplete | Do not present eligibility assurances; identify the missing input. |
| Sharing disabled | Personal marks stay usable; class statistics show the sharing requirement and route to Profile. |
| Session expired | Explain that VTOP sign-in is needed, preserving the account and other local data. |
| Plan baseline changed | Re-evaluate the plan and explain which synced data changed. |

## 7. Prototype and evaluation plan

Build a clickable prototype for Today, Attendance list, Course detail, Planner, OD details and Calendar before replacing the production navigation. Use synthetic academic data except for an explicitly approved private test case.

Evaluate with day scholars and hostellers, plus at least one student using large text or TalkBack. Ask participants to: find the next class; identify a course needing attendance; explain the OD 39/40 count; inspect an approval reason; plan two absence days; distinguish a saved plan from an actual absence; and recover from a login challenge failure.

Suggested goals, to validate rather than claim as measured results:

- Next class visible on first load without searching for a tool.
- OD reason details reachable in one tap from Today.
- A course's attendance history and planner reachable in at most two taps from its list.
- One course selection and one target selection per planning session.
- No disagreement between preview, saved plan, calendar and per-course results.
- No clipped essential text at 200% font scaling; complete keyboard, TalkBack and back-navigation behavior.

Test narrow phones, common phones, landscape and expanded windows; light/dark and existing color themes; offline use; partial refresh; long course/reason text; loading/error states; and process recreation. Usability findings should decide whether Campus belongs as a separate destination for frequent hosteller use or stays contextual.

## 8. Delivery sequence

1. Repair identity, units and calculation contracts described in the companion report.
2. Extract shared UI state and common course/result/status components.
3. Prototype the proposed navigation and the single planner; test the tasks above.
4. Implement Attendance and Course detail first, connecting existing entry points.
5. Replace duplicate planning surfaces with the shared planner and Calendar integration.
6. Reorganize Today, Academics, Campus services and Profile, preserving access to existing features.
7. Validate themes, accessibility, upgrades and device login/OD flows before release.

The recommended product direction is **fewer choices up front, deeper detail on demand, and one trusted answer across screens**. Achieving that requires the shared engine and snapshot contracts as much as the visual changes.

## 9. Sources

### Current app and supplied evidence

- **U1:** [fragment_home.xml](/Volumes/SalluSSD/StudentCC-main/app/src/main/res/layout/fragment_home.xml) and [HomeFragment.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/fragments/HomeFragment.java).
- **U2:** [bottom_navigation.xml](/Volumes/SalluSSD/StudentCC-main/app/src/main/res/menu/bottom_navigation.xml) and [MainActivity.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/activities/MainActivity.java).
- **U3:** [fragment_attendance_calculator.xml](/Volumes/SalluSSD/StudentCC-main/app/src/main/res/layout/fragment_attendance_calculator.xml) and [AttendanceCalculatorFragment.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/fragments/AttendanceCalculatorFragment.java).
- **U4:** [SkipAdvisorFragment.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/fragments/SkipAdvisorFragment.java), [StudentCCStatisticsBinder.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/widgets/StudentCCStatisticsBinder.java) and [UniCCInsightsBinder.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/widgets/UniCCInsightsBinder.java).
- **U5:** [themes.xml](/Volumes/SalluSSD/StudentCC-main/app/src/main/res/values/themes.xml), [styles.xml](/Volumes/SalluSSD/StudentCC-main/app/src/main/res/values/styles.xml) and fixed color assignments in U3.
- **U6:** [OD Details fragment](</Users/salman_malvasi/.codex/attachments/a86f31bd-0f3f-4aa1-ad8e-b8407c4d01fa/Pasted text.txt>), [dialog_official_od.xml](/Volumes/SalluSSD/StudentCC-main/app/src/main/res/layout/dialog_official_od.xml) and [OfficialOdDialogFragment.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/fragments/dialogs/OfficialOdDialogFragment.java).
- **U7:** [Error 104 screenshot](</Users/salman_malvasi/Downloads/WhatsApp Image 2026-11-25 at 18.01.12.jpeg>) and [VTOPLoginPage.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/sync/VTOPLoginPage.java).
- **U8:** [StatsCarouselAdapter.java](/Volumes/SalluSSD/StudentCC-main/app/src/main/java/com/salmanmalvasi/studentcc/adapters/StatsCarouselAdapter.java).

### Official guidance consulted on 25 November 2026

- **D1:** [Android layout and navigation patterns](https://developer.android.com/design/ui/mobile/guides/layout-and-content/layout-and-nav-patterns).
- **D2:** [Android grids and units](https://developer.android.com/design/ui/mobile/guides/layout-and-content/grids-and-units).
- **D3:** [Android 14 font scaling](https://developer.android.com/about/versions/14/features).
- **D4:** [Android mobile accessibility foundations](https://developer.android.com/design/ui/mobile/guides/foundations/accessibility) and [accessibility for Views](https://developer.android.com/guide/topics/ui/accessibility/views/apps-views).
- **D5:** [Android edge-to-edge design](https://developer.android.com/design/ui/mobile/guides/layout-and-content/edge-to-edge).
- **D6:** [Android predictive-back design](https://developer.android.com/design/ui/mobile/guides/patterns/predictive-back).
- **D7:** [Android architecture recommendations for Views](https://developer.android.com/topic/architecture/views/recommendations-views), supporting the shared state approach in the companion report.

The four-destination proposal, wireframes, precise style values, content grouping and evaluation targets are project recommendations. The public references support the platform principles; they do not establish student preferences or validate these particular screens. A detailed Material bottom-sheet page required JavaScript and was not used as evidence for a claimed usability rule.
