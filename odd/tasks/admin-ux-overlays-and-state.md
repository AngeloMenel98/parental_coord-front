# admin-ux-overlays-and-state

Objective: close five frontend UX gaps found by exploration, in the agreed order
(back-handling → admin loading/errors → tab state retention → pull-to-refresh →
scroll pagination). One work-unit commit per improvement.

Branch: to be cut from `develop` after PR #12 (`feat/silent-refresh`) merges; work
starts on `feat/silent-refresh` if develop is not updated. Delivery strategy: each
task is its own Conventional Commit with tests and docs; never push or PR unless
the user asks.

Test runner: `./gradlew :shared:testDebugUnitTest`.

## Specs

S1. System-back navigation must not exit the app from full-screen overlays
    (Bond wizard, PDF preview, report-activities overlay in AdminScreen). The
    user said: "hacemos las mejoras en este orden: 1, 4,2,3,5" — improvement 1 is
    "System-back navigation for full-screen overlays (dead-end)" (exploration
    finding, AdminScreen.kt:24–53). Note: CreateActivitySheet.kt:102–104 records
    that `androidx.activity.compose.BackHandler` did not compile earlier; verify
    whether it compiles now before choosing the mechanism.

S2. Admin loading/errors (improvement 4 in the user's order): Admin lists must
    show a skeleton while loading instead of an empty hint that looks like "no
    data", and Admin errors must surface through the shared snackbar pattern
    (consumeSnackbar) used by Expenses/Notifications/Activities, not the inline
    ErrorBanner with "Descartar" (AdminScreen.kt:132–152).

S3. Tab state retention (improvement 2 in the user's order): switching bottom
    tabs must not destroy and refetch the VM; scroll position, filters and open
    detail survive a tab switch (App.kt ~380–460 DisposableEffect teardown).

S4. Pull-to-refresh on Home and Activities (improvement 3 in the user's order),
    matching the PullToRefreshBox pattern of NotificationsScreen.kt:197.

S5. Pagination by scroll (improvement 5 in the user's order): LoadMoreRow tap
    buttons in NotificationsScreen and ExpensesScreen become (or are complemented
    by) scroll-end triggers via a single shared component.

Non-goals: i18n/resources migration; attachment image rendering.

## Tasks

T1, S1, inline/worker — DONE (mxhj9j90-2-t3me). BackPressHandler expect/actual in
    core.ui.components (android: BackHandler via existing activity-compose 1.9.3
    dep, shared/build.gradle.kts:74; iOS: no-op), wired on BondWizard (shared
    decision `adminWizardBackPopsStep` with the ‹ button), report-activities
    overlay and PdfPreview. Commit: `fix(admin): system back returns from
    overlays instead of exiting`.
T2, S2, inline/worker — DONE (mxhjfti9-3-elrj). ContentListSkeleton on
    UsersTab/BondsTab first load (EmptyHint only after load), SummaryStrip
    hidden during first bonds load, BondHealthCard skeleton bars while health
    loads, inline ErrorBanner replaced by shared SnackbarHostState/consumeSnackbar
    (snackbarMessage queued in AdminUiState; wizard/dialog inline surfaces
    preserved), Switch semantics labels added. Commit: `fix(admin): skeletons
    while loading, snackbar error surfacing`.
T3, S3, inline/worker — DONE (mxhjw37r-4-bdzs). RetainedTabViewModels session
    holder in App.kt (lazy acquire, identity-switch destroy, destroyAll), keyed
    on (bondId, currentUserId), deliberately NOT token (silent refresh rotates
    it); tab screens wrapped in SaveableStateProvider; swipe-open ids converted
    to rememberSaveable; realtimeManager rekeyed token→httpClient (tokenProvider
    re-reads session per handshake). Refresh: activities/expenses fresh via
    retained realtime collectors, no forced refetch; thirdparty keeps re-entry
    refetch (no realtime feed); notifications overlay untouched. Commit:
    `refactor(nav): retain tab view models and scroll state across switches`.
T4, S4, inline/worker — DONE. Worker left complete partial edits (kept, verified
    this session): PullToRefreshBox on Home content and Activities rail states,
    NotificationsScreen idiom (isRefreshing with content on screen, never back to
    the skeleton); in-flight guard coalesces the pull into the running load
    (loadJob?.isActive); failed refresh uses the SAME error channel and keeps the
    content; HomeViewModel fetch extracted (fetchHomeSummary). 6 new tests.
    Evidence: :shared:testDebugUnitTest 815 tests / 0 failures; assembleDebug
    green. Commit: `feat(home): pull-to-refresh on Home and Activities`.
T5, S5, inline — Shared LoadMoreRow in core/ui/components (isLoadMoreRowVisible
    + shouldAutoLoadMore pure rules + LaunchedEffect scroll-end trigger over
    LazyListState; tap button kept as accessible fallback); Notifications and
    Expenses adopt it (private copies deleted) passing their LazyListState.
    Evidence: RED compile (unresolved refs) then 824 tests / 0 failures (9 new
    rule tests); assembleDebug green. Commit:
    `refactor(lists): derive load-more from scroll position in one component`.

## Log

L1. (verbatim) "hay algo que quedo pendiente en el front de la ultima sesion que
hicimos?"
L2. (verbatim) "busquemos mejoras"
L3. (verbatim, deciding the order) "hacemos las mejoras en este orden:
1, 4,2,3,5"
L4. T1 evidence: worker RED (unresolved adminWizardBackPopsStep → BUILD FAILED)
    then GREEN; parent reran `:shared:testDebugUnitTest --tests
    "*AdminWizardBackTest*"` exit 0. Worker totals: 798 tests / 0 failures /
    87 suites; `:androidApp:assembleDebug` exit 0. iOS actual verified by source
    review only (no native toolchain on Linux). Risk: item 1 (iOS no-op
    unverified by native compilation; back interception is
    instrumentation-only).
L5. T2 evidence: worker RED (unresolved snackbarMessage/consumeSnackbar → BUILD
    FAILED) then GREEN (4 new tests); parent reran focused command exit 0. Forced
    rerun totals 802 tests / 0 failures / 88 suites; assembleDebug exit 0.
    Deferred (cheapness gate): BondHealthStrip detail header, StatusChip copy
    nuance. Risk: item 1 (composition rendering is instrumentation-only).
L6. T3 evidence: worker RED (unresolved RetainedTabViewModels) then GREEN (7
    tests); parent reran focused command exit 0. Forced rerun totals 809 tests /
    0 failures / 89 suites; assembleDebug exit 0. No existing test asserted the
    old destroy-on-dispose contract, so no test was rewritten. Risks: composition
    restore verified by build+review only; realtimeManager key change deliberate,
    re-confirm under T5 review; unreadBadge/unreadPoller still remember(token)
    (pre-existing, follow-up outside S3).
L7. User stopped the session after T3 ("podes parar el trabajo aca y marcar para
    una futura sesion que es lo que falta"). T4 worker cancelled mid-run: partial
    uncommitted edits on Home/Activities refresh are in the tree, unverified.
    T5 untouched. Branch feat/admin-ux-overlays holds T1-T3 as commits 08419d5,
    634627f, 645ecf9 (stacked on feat/silent-refresh, PR #12 open).
L8. T4 resumed and closed. Worker's partial edits were read in full and kept as
    they were complete and coherent — no rewrite needed. Fresh-forced test run
    (results cleaned first: the first build was all UP-TO-DATE, stale results)
    815 tests / 0 failures / 91 suites; assembleDebug green. Commit dca6da3.
    First work-unit commit since origin/main surpassed ~400 authored lines; the
    feature branch stacks on feat/silent-refresh, so slice sizes stay reviewable
    per branch and delivery shape gets chosen when publishing.
L9. T5 closed. RED observed (unresolved refs in the new rule test) before the
    component existed; GREEN 824 tests / 0 failures / assembleDebug green
    (commit 244ed24). Auto-chaining safety comes from the VM guards
    (isLoading || isLoadingMore || !canLoadMore) and canLoadMore dedupe —
    pre-existing. ALL FIVE TASKS DONE. Risks of T5: chained auto-load against a
    backend lying about `total` loops (pre-existing, also reachable by repeated
    taps); composition trigger behavior verified by tests of the pure rules +
    build only (no UI-test infra in the repo).
