# Releasing

Releases are semi-automated using [pnpm's native release management](https://pnpm.io/versioning) and follow the [PostHog SDK releases process](https://posthog.com/handbook/engineering/sdks/releases).

`posthog-kmp` publishes to [Maven Central](https://central.sonatype.com/artifact/com.posthog/posthog-kmp) as `com.posthog:posthog-kmp` (plus the per-target `-android`, `-jvm`, `-iosarm64`, `-iossimulatorarm64`, `-iosx64`, `-macosarm64`, `-js`, and `-wasm-js` variants). Kotlin Multiplatform consumers resolve the right platform artifact through Gradle. Native Swift and JavaScript consumers should continue using `posthog-ios` and `posthog-js` directly; those non-KMP packages are intentionally not published here.

## How versioning works

pnpm's release management does not natively support Gradle/Maven, so the version lives in two places kept in lockstep by CI:

- **`package.json`** — a private version carrier (`"private": true`, never published to npm). `pnpm version -r` owns and bumps this.
- **`version.properties`** — the source of truth the Gradle build reads. `scripts/bump-version.sh` syncs it from `package.json` during release.

You never edit either by hand for a release — change intents drive the bump.

## Recording a change intent

When making a change that should appear in the changelog, record a change intent (requires pnpm >= 11.13 — no `pnpm install` needed, the tooling is built into pnpm):

```bash
# Describe your change — pick patch / minor / major and write a summary
pnpm change
```

This writes a file to `.changeset/`. **Commit it with your PR.**

## How to trigger a release

1. **Add a change intent** to your PR (see above).
2. **Merge the PR** into `main`. No release label or manual tagging is required.

On merge, the `Release` workflow first checks that the version on `main` was
released (see [Unfinished releases](#unfinished-releases)), then runs:

1. **Prepare** — uses `pnpm version -r` to consume all pending change intents,
   bump `package.json`, update `CHANGELOG.md` and `.changeset/ledger.yaml`.
   `scripts/bump-version.sh` syncs `version.properties`, and the result is
   captured as a patch artifact (with a pinned sha256). Changelog entries are
   pnpm's plain summaries — no commit-link/author enrichment; add any thanks
   to the intent text itself.
2. **Verify** — re-applies the patch on a clean checkout, checks the versions
   are consistent, checks the tag and GitHub release don't already exist, and
   builds every Maven publication without uploading or signing it.
3. **Approval** — waits for a maintainer to approve the `Release` environment
   (requested in Slack, see below).
4. **Release** — applies the verified patch (after confirming `main` hasn't
   moved), commits the version bump to `main`, publishes all targets to Maven
   Central, then creates the Git tag (e.g. `0.1.0`, no `v` prefix) and a GitHub
   Release. The release notes include any untagged versions back to the last tag.

A run whose trigger commit is no longer the tip of `main` (a duplicate push
event, or a run superseded by a newer merge) skips itself instead of failing
when a newer commit touched `.changeset/*.md`, since that commit's run (or the
version bump) owns the release. If no newer commit did and releasable change
intents are pending, the run fails so they aren't stranded; re-run `Release`
via `workflow_dispatch`.

Tests are intentionally **not** re-run during release — CI already gates every PR
and push to `main`; the release publishes the approved commit.

## If a release fails

- **Before the version-bump commit lands on `main`** (prepare, verify, or the
  patch/publish steps up to the commit): nothing was mutated and the change
  intents are untouched. Fix the cause and use **Re-run all jobs**, or dispatch
  the `Release` workflow again.
- **After the version-bump commit** (publish, tag, or GitHub release failed):
  the change intents are consumed, so re-running `Release` finds nothing. Run the
  **Republish Release** workflow instead (Actions → Republish Release). It
  publishes the version already committed on `main` and creates the tag and
  GitHub release, skipping whatever already exists. Tick `skip_publish` if the
  artifacts already made it to Maven Central. It requires the same `Release`
  environment approval. When it succeeds, it replies in the failed release's
  Slack approval thread, or posts to the channel if it can't find that thread
  (the thread artifact expires after 30 days).

### Unfinished releases

`Release` stops before approval when the version on `main` has no Git tag, so the
next release can't bump past a version that never shipped. It also stops when no
change intents are pending, so **Re-run all jobs** on a half-finished release fails.

1. Run **Republish Release** with `ref` set to the
   `chore: release X.Y.Z [version bump]` commit. The default, `main`, would also
   publish anything merged since then. Tick `skip_publish` if the version is
   already on Maven Central. **Re-run failed jobs** on the earlier run only helps
   if it failed before that commit; after it, the job stops because `main` moved.
2. Re-run the blocked `Release` run, or dispatch `Release` on `main` if `main` has
   moved since.
3. Only if the version can't be published, abandon it: merge a change intent that
   fixes the problem and dispatch `Release` with `allow_untagged`. The next
   version's release notes include the abandoned version's changes. Don't abandon
   a version that is already on Maven Central; finish it with `skip_publish`.

## Failed or cancelled release

The independent [release failure notification workflow](.github/workflows/release-failure-notification.yml) checks every completed main-branch `Release` run and alerts if a job failed, timed out, or was cancelled. It still runs when GitHub Actions stops the release mid-run, so it covers cases the in-run "Send failure event to PostHog" job cannot. This includes runner startup failures and cancellations with job records. It only acts on runs that a push or a manual dispatch started in this repository.

It also alerts when the run did not succeed, no job failed, and the "Release and publish" job never appeared in the job list. Once that job succeeds, alerts describe follow-up problems, such as a skipped released Slack notification, instead of claiming the release failed.

Cancelled runs with no jobs are ignored, including superseded queued runs and manual cancellations before any job is created. A rejected approval is also ignored when the release job failed before running any step and the rejection-reply step confirms the rejection in the same attempt.

Job inspection retries transient GitHub API failures up to three times. If inspection still fails, it logs the error and posts a fallback alert with the overall run status and logs link so the release can be checked manually.

Alerts reply to the approval thread in `#approvals-client-libraries`. The release workflow saves the thread timestamp in a run artifact for 30 days, independently of release approval. Failed-job reruns reuse the latest available thread from the same or an earlier attempt. If the timestamp is missing or invalid, the alert falls back to a new channel message. The workflow must be present on the default branch to run.

## Release approval

Every release requires approval from the Client Libraries team via the `Release` GitHub environment. The request is posted to `#approvals-client-libraries` on Slack.

## Required configuration

The `Release` workflow depends on the following being set up (see the [handbook](https://posthog.com/handbook/engineering/sdks/releases)):

- **`Release` GitHub environment** with required reviewers and the `GH_APP_POSTHOG_KMP_RELEASER_APP_ID` / `GH_APP_POSTHOG_KMP_RELEASER_PRIVATE_KEY` secrets (a dedicated `Releaser (posthog-kmp)` GitHub App).
- **Maven Central secrets in the same `Release` environment**: `SONATYPE_USERNAME`, `SONATYPE_PASSWORD`, `GPG_PRIVATE_KEY`, and `GPG_PASSPHRASE`. Both [Release](.github/workflows/release.yml) and [Republish Release](.github/workflows/republish.yml) pass them to the Maven Central publish step.
- **Org secrets/vars** scoped to the repo: `SLACK_CLIENT_LIBRARIES_BOT_TOKEN`, `POSTHOG_PROJECT_API_KEY`, `SLACK_APPROVALS_CLIENT_LIBRARIES_CHANNEL_ID`, `GROUP_CLIENT_LIBRARIES_SLACK_GROUP_ID`.

## Rotating Sonatype / GPG credentials

Follow [Android's rotation instructions](https://github.com/PostHog/posthog-android/blob/main/RELEASING.md#rotating-sonatype-user-token) to generate the credentials. Update them under [Settings > Environments](https://github.com/PostHog/posthog-kmp/settings/environments) > **Release** > **Environment secrets**.

Android uses [Actions repository secrets](https://github.com/PostHog/posthog-android/settings/secrets/actions) rather than environment secrets. Update the shared credentials in both places and verify a signed publication from each repository before retiring the old credentials.
