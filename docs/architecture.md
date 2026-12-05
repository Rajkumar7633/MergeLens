# MergeLens architecture

MergeLens runs as a self-hosted stack. Spring Boot services exchange events through Kafka. PostgreSQL holds the review state and transactional outbox. Redis supports deduplication and progress hints. The React dashboard reads the review API over HTTP and follows active runs through server-sent events.

## Deployment map

```mermaid
flowchart LR
    GitHub["GitHub"]
    Reviewer["Reviewer or patch client"]
    subgraph Stack["Self-hosted Compose stack"]
        UI["React dashboard"]
        Gateway["Webhook gateway"]
        API["Review API"]
        Orchestrator["Orchestrator"]
        Workers["Specialist and verifier workers"]
        Poster["Review poster and Checks publisher"]
        Feedback["Feedback service"]
        DB[("PostgreSQL and outbox")]
        Bus[("Kafka")]
        Cache[("Redis")]
    end

    Reviewer --> UI
    Reviewer -->|"Patch API"| API
    UI -->|"HTTP and live progress"| API
    GitHub -->|"Signed webhooks"| Gateway
    Gateway --> DB
    API --> DB
    DB -->|"Outbox relay"| Bus
    Bus --> Orchestrator
    Bus --> Workers
    Bus --> Poster
    Bus --> Feedback
    Orchestrator --> DB
    Workers --> DB
    Feedback --> DB
    Poster --> DB
    Gateway --> Cache
    Orchestrator --> Cache
    Workers --> Cache
    Poster -->|"Approved reviews, statuses and Checks"| GitHub
```

## GitHub review sequence

```mermaid
sequenceDiagram
    participant G as GitHub
    participant W as Webhook gateway
    participant D as PostgreSQL
    participant K as Kafka
    participant O as Orchestrator
    participant A as Agent workers
    participant R as Reviewer via API
    participant P as Review poster

    G->>W: Signed pull request event
    W->>D: Record delivery and enqueue event
    D-->>K: Relay outbox event
    K-->>O: Pull request event
    O->>G: Verify head and fetch diff
    O->>D: Save patch, review rules and task events
    D-->>K: Relay task events
    K-->>A: Specialist review tasks
    A->>D: Save checkpoints, findings and evidence
    D-->>K: Relay result events
    K-->>O: Specialist results
    O->>D: Create verifier tasks for selected findings
    D-->>K: Relay verifier task events
    K-->>A: Verification tasks
    A->>D: Save verification results
    D-->>K: Relay verifier result events
    K-->>O: Verification results
    O->>D: Aggregate the draft
    R->>D: Preview and record decision through review API
    opt Draft approved
        D-->>K: Relay approval event
        K-->>P: Approval event
        P->>G: Verify the PR head and submit approved review
        P->>D: Persist confirmed GitHub review ID
        P->>G: Publish commit status
    end
```

An uploaded patch enters through the review API. The API stores the patch and queues planning in one database transaction. Uploaded patches use the heuristic agents and can be finalized in the workspace for export.

## Failure and recovery

| Scenario | Behavior |
| --- | --- |
| Duplicate webhook | The gateway records delivery identity, and the orchestrator reuses the run for the same PR head. |
| Agent interruption | Tasks have leases and checkpoints. Expired leases can be reclaimed. A reviewer can also retry failed or timed-out tasks on the current draft. |
| Deadline reached | The orchestrator can finalize a partial draft and report unfinished agents. |
| New PR head | A newer commit supersedes older pending drafts. Decisions and publishing check the current head. |
| Interrupted GitHub submission | The posting worker reconciles an existing review using its persisted marker. Once the review ID is confirmed, commit-status updates can retry independently. |
| Remote model unavailable | GitHub reviews can fall back to local heuristics, and the dashboard marks reduced confidence. |

## Operational boundaries

- GitHub App credentials, reviewer tokens, webhook secrets, and provider keys are supplied through environment configuration or mounted files.
- In GitHub App mode, the human approval gate applies by default. Existing repository rules can opt in to the separate low-severity auto-post policy.
- Uploaded code is review input. The trusted source check runs only when a supported sandbox is available. The Compose workers have no host Docker socket.
- Fixture mode uses bundled sample data and records GitHub submissions in a local fixture file.
- Keep the dashboard and its read API private or behind your authentication proxy.

See [architecture decision records](adr/) for design history and the [README](../README.md) for setup.
