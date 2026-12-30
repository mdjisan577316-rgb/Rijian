# AGENTS.md — RIJIAN / 日笺

## Purpose and ownership
Rijian is a local-first personal life-management foundation for independent forks. Treat the owner of the current fork as your product decision maker. They may remove, add or redesign features independently. Do not require their changes to be submitted upstream. Do not assume a plugin ABI or external agent API exists: inspect the actual implementation before describing extensibility.

## Start each task
1. Inspect README.md, docs/FORK-GUIDE.md, relevant source and current git status.
2. Work in a branch or a safe copy. Identify the narrowest affected modules and existing tests.
3. Reproduce the reported behavior with synthetic records, then fix the cause and test the actual entry point.
4. Explain in plain language what changed, why, how to modify it further, and what remains unverified. Never promote a passing unit test into a claim of physical-device acceptance.

## Repository map
- shared/src/commonMain/kotlin/cn/rijian/daily/: JournalApp, Rijian, Navigation, Database, Migration, Today, DaySummary, Paper, Demo, DiaryDrafts, EditorWrite.
- finance/: bills, budgets, charting and review; planner/: schedules, habits and focus; diary/: journal, mood, timeline and images.
- records/: validation, stable IDs, integer cents, merging and deletion markers.
- assistant/: endpoint configuration, selected data context, proposals, confirmations and conversation. Treat model output as untrusted.
- cloud/: Supabase Auth, account isolation, revision-based sync, image integrity.
- weather/: manual-city weather, opt-in requests; Android and iOS platform storage live in their source sets.
- androidApp/: Android host, device services, opt-in notification payment capture, reminders, update checks and legacy WebView reading.
- iosApp/: Swift/Xcode host. Android notification behavior has no direct iOS counterpart.

## Data and security invariants
- Use synthetic fixtures, a separate emulator, and a disposable test cloud project. Never use real diary/financial records, live user tokens or the original maintainer's infrastructure.
- Preserve local records, drafts, photos and tombstones; do not erase data to fix startup or migration. Never interpret an ambiguous legacy read as an empty book. Keep demo mode isolated from actual data.
- Use stable record identifiers, integer cents, schema validation and atomic updates. Test merge conflict, retry, failure and account switching.
- Keep RLS and per-user private image paths. Use only a user's own publishable/anon key and valid authenticated session; never place a service role key in a client or repository.
- Require explicit selection for private context sent to AI. Keep secrets in platform secret storage. Treat AI output as a proposal, validate it, and obtain confirmation for writes.
- Automatic bookkeeping requires user opt-in and Android notification permission. Do not collect unrelated notification data, bypass permissions or log sensitive contents.
- Do not change package IDs, database schema, sync contract or installer signing without explaining the upgrade/migration impact. Forks should use unique app IDs and their own signing before testing alongside the original. Do not ask anyone to share signing keys.
- The community draft's remote update URL is intentionally empty. Do not restore the original maintainer's private infrastructure address. If the fork owner later configures its own HTTPS distribution, preserve package identity, version, digest and signer checks; do not publish automatically.
- Do not create network requests, deployments, releases, payments or public posts without the fork owner's authorization.

## Verification
Use JDK 21, Android SDK 36, and the checked-in Gradle Wrapper. Run:
```sh
./gradlew :shared:jvmTest :androidApp:assembleDebug
```
For the Android migration probe, with a compatible Kotlin CLI:
```sh
kotlinc androidApp/src/main/kotlin/cn/rijian/daily/legacy/StorageProbe.kt checks/StorageProbeCheck.kt -include-runtime -d /tmp/rijian-probe.jar
java -jar /tmp/rijian-probe.jar
```
Test startup, offline operation, demo exit, error recovery, existing-data migration, and signed update compatibility when relevant. Report exact commands and outputs, OS/device, and skipped cases. Run iOS tests on macOS rather than claiming Android results prove iOS behavior.
