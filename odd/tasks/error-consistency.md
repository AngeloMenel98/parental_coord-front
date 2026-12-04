# Error consistency — unify AdminApi on safeApiCall + Home partial-failure surfacing

Objective: make error handling consistent app-wide. Admin section stops
inventing local English error messages and reports exactly what the backend
sent (message + errorCode); Home surfaces partial endpoint failures per section
instead of silently nulling them. Builds on the existing `ApiResult.Error(code,
message, errorCode)` contract (R8) and the centralized `safeApiCall`.
Branch: `feat/error-consistency` (from develop @ 883dbcc).
Delivery: reviewable work-unit commits (~400 authored lines), tests and docs
in the same commit as the behavior.
Test runner: `./gradlew :shared:testDebugUnitTest`; compile gate
`./gradlew :shared:compileDebugKotlinAndroid` (0 lines matching `e:`); final
gate `./gradlew :androidApp:assembleDebug`.

## Allowed edit surfaces

shared/src/commonMain/kotlin/com/parental/shared/feature/activities/data/remote/**
shared/src/commonMain/kotlin/com/parental/shared/feature/thirdparty/data/remote/**
shared/src/commonTest/kotlin/com/parental/shared/feature/activities/data/remote/**
shared/src/commonTest/kotlin/com/parental/shared/feature/thirdparty/data/remote/**

## Specs

- S1 (user verbatim): "ok empeza por A, pero hace una branch nueva desde develop".
  Plan A = error-consistency package: T1 AdminApi → safeApiCall, T2 Home partial
  errors, T3 errorCode pass-through verification. No cache work here (Plan B).
- S2 (errors origin, user asked): backend sends the message (`message`/`error`,
  NestJS shape) and the stable `errorCode` (`CodedException.code`); the frontend
  manages/centralizes translation in `SafeApiCall` and generates local copy only
  when no response exists (`NETWORK_ERROR_MESSAGE`,
  `UNEXPECTED_RESPONSE_MESSAGE`). Admin currently violates this by catching
  locally and returning `ApiResult.Error(0, e.message ?: "Network error")`.
- S3 (T1): every AdminApi call parses errors through `safeApiCall` like the other
  APIs. No `catch (e ...)` returning `e.message` remains in AdminApi. Error
  bodies keep the NestJS parse (message string or list, `error` fallback) and
  surface the backend `errorCode` when present. HTTP status stays in `code`.
- S4 (T2): Home partial failures are surfaced per section with the existing
  `HomeErrorState` pattern: a failing section shows its error (or a stable
  "sin datos por error de conexión" degradation note), never silently vanishes.
  Compliance keeps its dedicated error slot; activities/balance get equivalent
  slots. A missing value because the section failed is distinguishable from a
  legitimately empty value.
- S5 (preserved behavior): all existing tests stay green; no copy changes in
  screens other than rendering the centralized error messages; Spanish copy
  only; no new color tokens; swipe/update flows untouched.
- S6 (T3): verify every remaining `ApiResult.Error` construction site passes
  through `safeApiCall` or the central plugin path; add one covering test
  asserting `errorCode` from a backend body (`{"message":"...","code":"..."}`)
  or the documented `CodedException` field shape reaches `ApiResult.Error`.

## Tasks

| ID | Spec | Route | Status | Commit |
|----|------|-------|--------|--------|
| T1 | S3 | inline (test-first) | done | b49e204 |
| T2 | S4 | inline (test-first) | done | 4b392ea |
| T3 | S6 | delegated | done | ebad656 + e5cc7f6 |
| T4 | S5 | inline | done | e5cc7f6 |

## Log

### L1 — user request (verbatim)

> de estas 10 .. cual crees que le da una mejora significativa a la app, porque tambien quiero mejorar la parte de errores.

> ok empeza por A, pero hace una branch nueva desde develop .. me gustaria saber si los errores vienen del backend o los gestiona el frontend?

### L2 — plan origin

From the 10-item improvement survey (explore subagent + verified): errors
package chosen as first work. Evidence: AdminApi.kt has 14 manual
`ApiResult.Error(0, e.message ?: "Network error")` sites; HomeApi.getHomeSummary
maps `ApiResult.Error -> null` per section (only compliance has an error slot);
`ApiResult.Error.errorCode` exists with default `null` (R8) so existing
call sites compile untouched.

### L3 — T1 done (AdminApi → safeApiCall)

- RED: new `AdminApiErrorPassthroughTest` (MockEngine): backend
  `message`+`code` not reaching Error (failed), message-list join failed,
  network exception surfaced `e.message` instead of the Spanish local copy
  (failed), delete-204 pin (passed). Fixed headerOf import path (io.ktor.http).
- GREEN: `SafeApiCall` now maps no-2xx through `HttpResponse.toApiError()` —
  single body parse, NestJS message, `code` passthrough as `errorCode` (R8).
  Existing `errorMessage()` kept (routes through `toApiError().message`) for
  its direct callers. New commonTest dep `ktor-client-mock` (version-pinned cos
  the project has no version catalog — see shared/build.gradle.kts note).
- AdminApi: all 14 manual `Error(0, "Network error")` sites removed; 17 calls
  now via `safeApiCall`; `addChildToBond` body switched from untyped map to
  `CreateBondChildRequest` (same polymorphic-serializer hazard the
  `CreateBondRequest` comment documents); `patch` helper now inline reified.
- Gates: full `:shared:testDebugUnitTest` green; `compileDebugKotlinAndroid`
  0 `e:` lines; `:androidApp:assembleDebug` green.

### L4 — T2 done (Home partial errors ride the central parser)

Survey claim correction (evidence over report): Home's partial degradation
ALREADY renders per section — `TodayCard` shows "No se pudo cargar la agenda
de hoy" (`agenda == null`), metrics show "sin dato" for null counts,
`ComplianceUnavailableCard` offers retry. The real S4 gap was transport: no
manual parse sites for the parallel errors.

- getCompliance → safeApiCall: NestJS message + `code` passthrough replace
  `status.description` (`Error(400, "Bad Request")`-style gone).
- getHomeSummary outer catch: rethrows CancellationException (was swallowed —
  structured-concurrency break), logs via apiLogger, returns
  NETWORK_ERROR_MESSAGE (kept compose-structure, not safeApiCall: the summary
  composes results, there is no single HttpResponse to parse).
- RED `HomeApiPartialErrorTest` (both failed), then GREEN; gates green.
- Not fixed on purpose: `HomeUiState.complianceError` is a ViewModel-derived
  field its tests pin, but no Screen reads it — the UI already has its own
  ComplianceUnavailableCard. Flagged for T4 cleanup decision.

### L5 — T3 done (every remaining manual error site → safeApiCall)

Beyond the planned S6 verification, the survey's error sites were wider: the
remaining manual sites rode through this task:

- NotificationsApi: 4 sites (`list`, `unreadCount`, `markRead`, `markAllRead`)
  + its own private `NotificationApiErrorDto`-based errorMessage removed —
  everything via safeApiCall; success DTO→domain conversion now rides
  `ApiResult.map` (new extension in `ApiResultExt.kt`: transforms the success,
  passes the error untouched with code/message/errorCode intact).
- ExpensesApi: 12 sites (list/summary/get/patch/post/presign/confirm/convert/
  delete/approve/reject/pay) + its `toApiError` duplicate removed.
  ⚠ Correction (L6): the `ApiErrorBody` import line was left behind at this
  commit and removed later as part of T3's final sweep. Unit endpoints (confirm/convert/delete) now
  `safeApiCall<Unit>` — pinned `ExpensesApiErrorPassthroughTest`: 200 with a
  JSON body still maps `Success(Unit)`, and error 403 body exposes
  message+`EXPENSE_NOT_YOURS` code.
- Pin updated, intent preserved: `ExpensesScreenContractTest` asserted the raw
  substring `"setBody(body)"`; the PATCH-body contract (hand-built JSON via
  `toPatchBody()`, never the data class) is unchanged and the pin now asserts
  `setBody(request.toPatchBody())`.
- Routes count for redeploy: AdminApi (T1, 17), HomeApi (T2, 2), ExpensesApi
  (12), NotificationsApi (4) — 35 call sites total now ride the single parser.
- Gates: full suite green (783+), compile 0 `e:`, assembleDebug green.

### L6 — T3 completion (delegated worker, ActivitiesApi + ThirdPartiesApi)

- Pre-edit grep found a third stale importer of ActivitiesApi's
  `ApiErrorBody`: `ExpensesApi.kt:5` (import line only, no usage) — left
  behind by L5. Parent removed the line itself (surfaces unchanged) and
  corrected L5's "import gone" claim (see L5 correction note).
- Worker converted ActivitiesApi (18 sites) and ThirdPartiesApi (5 sites),
  deleting both private `ApiErrorBody`/`toApiError` copies; KDoc preserved
  (3 wording spots named deleted mechanics — reworded, semantics kept).
- TDD: 5 new MockEngine tests; 4 RED pre-edit (Activities single-shape test
  passed pre-edit — kept as seam pin, not claimed RED). After: 790 tests /
  0 failures; compile 0 `e:`; assembleDebug green; parent re-observed
  suite+assemble and verified route strings byte-identical vs HEAD.
- Behavior change (intended): `ThirdPartiesApi.getMyGrant` now parses error
  bodies (was `status.description`-only, errorCode null).
- Total: 77 call sites now ride the single parser; the only remaining manual
  catch is HomeApi's composable outer catch (intentional, see L3/L4).

### L7 — feature close (Plan A complete)

- All tasks done, gates green on every slice. One mid-route correction
  (stale ExpensesApi import) reported by the worker, fixed by parent.
- NOT done on purpose: refresh-token contract (backend scope); unused
  `HomeUiState.complianceError` field (UI renders its own card; field is
  pinned by ViewModel tests — candidate for a small future cleanup).
- Delivery shape: 5 work-unit commits on `feat/error-consistency` since
  develop; push/PR remains the user's call.
