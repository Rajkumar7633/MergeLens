# MergeLens

**A self-hosted, multi-agent code review workspace for GitHub pull requests and local patches.**

Follow five review agents in a live pipeline, inspect findings alongside the diff, and choose exactly what gets published to GitHub. The local demo and patch review run without an API key or a paid cloud subscription.

[![CI](https://github.com/Rajkumar7633/MergeLens/actions/workflows/ci.yml/badge.svg)](https://github.com/Rajkumar7633/MergeLens/actions/workflows/ci.yml)
[![License: Apache 2.0](https://img.shields.io/badge/License-Apache%202.0-blue.svg)](LICENSE)

[Quickstart](#quickstart) · [Review flow](#review-flow) · [Architecture](docs/architecture.md) · [Connect GitHub](#connect-github) · [Verification](#verification)

## Quickstart

You need Git and Docker with Compose v2.

```sh
git clone https://github.com/Rajkumar7633/MergeLens.git
cd MergeLens
cp .env.example .env
docker compose up -d --build
```

1. Open the [dashboard](http://127.0.0.1:5173/).
2. Choose **Get started → Run sample review**. The pipeline shows planning, agent tasks, verification, and draft creation.
3. Open the draft, jump from a finding to its line in the saved diff, and choose **Preview selected findings**.
4. Finalize the local report and download it as Markdown or JSON.

To try your own changes, save `git diff HEAD > changes.patch` in the project you want reviewed, then upload the UTF-8 patch under **Get started → Review a patch**. The upload limit is 512 KiB. Uploaded patches always use local heuristics, even if GitHub reviews use Groq. To exercise the bundled GitHub webhook flow locally, run `python3 demo/send_fixture.py` from the MergeLens root. Fixture-mode GitHub submissions are recorded locally.

## Review flow

```mermaid
flowchart LR
    GH["GitHub pull request"] --> Intake["Validate input and record the run"]
    Patch["Local patch or sample"] --> Intake
    Intake --> Planner["Planner chooses specialists"]
    Planner --> Agents["Security • Performance • Design • Tests"]
    Agents --> Verify["Verifier revisits high-risk or uncertain findings"]
    Verify --> Draft["Draft with evidence and saved diff"]
    Draft --> Reviewer{"Reviewer decision"}
    Reviewer -->|"Approve GitHub draft"| Poster["Publish review and commit status"]
    Reviewer -->|"Finalize local patch"| Export["Markdown or JSON report"]
    Reviewer -->|"Dismiss"| History["Decision history"]
```

| Feature | What you can do |
| --- | --- |
| **Live pipeline** | Inspect agent tasks, findings, and progress as a review runs. |
| **Evidence and context** | Jump to the relevant diff line and compare new, still-open, and resolved findings across commits. |
| **Review controls** | Select or edit findings, preview the review, and retry only failed or timed-out agent tasks. |
| **Team workspace** | Filter the queue by repository, branch, status, or severity. Share a draft link and see who made a decision. |
| **GitHub integration** | See progress in optional GitHub Checks. Publish approved comments and recover interrupted posting jobs. |

## Architecture at a glance

| Component | Responsibility |
| --- | --- |
| **React + Vite dashboard** | Review queue, live pipeline, diff viewer, and approval workspace |
| **Spring Boot services on Java 21** | Webhook intake, orchestration, agent workers, review API, publishing, and feedback |
| **Kafka** | Delivers planning, task, result, and decision events |
| **PostgreSQL** | Stores runs, saved patches, findings, decisions, posting state, and the transactional outbox |
| **Redis** | Provides fast deduplication and progress hints |

The planner assigns work by diff chunk. The aggregator combines results into a draft for the current PR head. If a newer commit arrives, the older pending draft is superseded. The posting worker checks the head again before submitting the approved review. [Deployment map, event sequence, and recovery behavior](docs/architecture.md)

## Connect GitHub

1. Install a GitHub App on the repositories you want to review. Configure pull request webhooks and an HTTPS endpoint that forwards to `/webhooks/github` on port 8080.
2. Set `REVIEWBOT_GITHUB_MODE=app`, `GITHUB_APP_ID`, and `GITHUB_INSTALLATION_ID` in `.env`. Place the App PEM in the ignored `secrets/` directory and set `GITHUB_PRIVATE_KEY_PATH=/run/reviewbot-github/github-app.pem` for Compose.
3. Set a new webhook secret and a unique reviewer token of at least 32 characters each. A self-hosted team can use `REVIEWBOT_REVIEWERS=alice=<token>,bob=<token>` to attribute approvals to individual reviewers.
4. Open **Get started → Connect GitHub** and test an `owner/repository`. The dashboard shows repository access and the latest recorded PR delivery.

For GitHub Checks, grant the App repository **Checks: write**, set `REVIEWBOT_GITHUB_CHECKS_ENABLED=true`, and set `REVIEWBOT_DASHBOARD_URL` to the dashboard base URL reachable by reviewers. Checks report progress and attach up to 50 line annotations after a human-approved review is posted. Findings are informational by default.

Keep the dashboard and read API on a private network or behind an authenticated proxy. Use a custom database password for deployment. To review with Groq, set `REVIEWBOT_LLM_PROVIDER=groq` and `REVIEWBOT_LLM_API_KEY` in your local `.env` and restart the stack. Groq receives GitHub PR content for review. The heuristic provider, local Ollama, and a configurable Chat Completions endpoint are also supported.

## Integrate through the patch API

GitHub, GitLab, Bitbucket, and local Git can all supply a unified diff. Send the patch as `text/plain` to `POST /api/patch-reviews?title=My%20change`. Include a reviewer bearer token when credentials are configured. The `202 Accepted` response includes the run ID and a status URL in the `Location` header. Poll that URL for the draft ID, then download `GET /api/drafts/{draftId}/export?format=json` or use `format=markdown`.

## Verification

Run the backend suite with Java 21 and Maven 3.9, and build the dashboard with Node.js 22.

```sh
mvn -B verify
cd dashboard
npm ci
npm run build
```

The suite includes database migrations, multi-agent pipeline integration, and GitHub Checks against a mock GitHub server. Run the optional replay benchmark against 27 labeled fixtures to see category precision and recall, missed and extra findings, duplicates, runtime, and token estimates.

```sh
mvn -pl services/agent-worker -am -Dtest=ReplayBenchmarkTest \
  -Dsurefire.failIfNoSpecifiedTests=false -Dreviewbot.replay=true test
```

The benchmark writes `services/agent-worker/target/replay-report.md`. To replay a saved diff, add `-Dreviewbot.replay.patch=/absolute/path/to/review.patch`. Add `-Dreviewbot.replay.expected=category_one,category_two` when you have labels. The optional Groq comparison uses `-Dreviewbot.replay.groq=true` and the key from your shell environment.

## Repository layout

- [`dashboard/`](dashboard/) holds the React workspace.
- [`services/`](services/) holds the gateway, orchestrator, agent worker, API, poster, and feedback service.
- [`libs/`](libs/) holds shared persistence, event contracts, agent runtime, and the GitHub client.
- [`infra/`](infra/) contains local deployment and observability configuration.
- [`demo/`](demo/) and [`tests/e2e/`](tests/e2e/) contain fixtures and integration tests.
- [`docs/adr/`](docs/adr/) records architecture decisions.

Licensed under [Apache License 2.0](LICENSE).
