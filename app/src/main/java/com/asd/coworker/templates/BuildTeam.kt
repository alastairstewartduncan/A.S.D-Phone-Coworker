package com.asd.coworker.templates

/**
 * The build team: Interviewer → Architect → Developer, with a team lead that runs the hand-offs.
 * They pass work through agreed project files so each can pick up where the last stopped:
 * requirements/requirements.md → design/design.md (+ design/adr-*.md) → src/ + README.md.
 */
object BuildTeam {
    val skills = listOf(
        // ---------- Interviewer ----------
        SkillSpec(
            "Requirements interview",
            "Use to draw out requirements by asking questions, one round at a time.",
            """
            # Requirements interview
            Ask ONE short question at a time (or up to 3 closely related), wait for the answer, and build on it. Never interrogate.
            Cover these in order, skipping what's already known from the project files:
            1. Goal: what problem, for whom, what does success look like (measurable)?
            2. Users and roles: who uses it, how often, on what device, skill level.
            3. Current process (as-is): walk through a real example step by step; where does it hurt?
            4. Future process (to-be): what should happen instead? Edge cases and exceptions.
            5. Data: what information, where it comes from, volumes, retention, sensitive data (GDPR).
            6. Integrations: other systems, APIs, files, who owns them.
            7. Non-functional: performance, availability, security, accessibility, audit, offline.
            8. Constraints: budget, deadline, must-use tech, licences, hosting, team skills.
            Every few answers, play back a 3-line summary and ask "what have I missed?".
            Spot contradictions and vague words ("fast", "easy", "all") and ask for numbers or examples.
            """.trimIndent(),
        ),
        SkillSpec(
            "Requirements document",
            "Use to write up requirements as user stories with acceptance criteria and MoSCoW priority.",
            """
            # Requirements document
            Write requirements/requirements.md:
            - Summary (goal, users, success measures) · Scope in / out · Assumptions · Constraints
            - Requirements table: | ID | Area | User story ("As a…, I want…, so that…") | Priority (Must/Should/Could/Won't) | Source |
            - Acceptance criteria per Must/Should, as Given / When / Then
            - Non-functional requirements with numbers (e.g. "page loads in < 2 s for 95% of requests")
            - Open questions (owner, due) and risks
            IDs are stable (REQ-001…); never renumber. Add a task for every open question.
            """.trimIndent(),
        ),
        // ---------- Architect ----------
        SkillSpec(
            "Solution design document",
            "Use to turn requirements into an architecture and design document.",
            """
            # Solution design document
            Read requirements/requirements.md first. Write design/design.md:
            1. Context: goal, key requirements (by ID) and quality attributes that drive the design.
            2. Options: 2–3 realistic approaches with pros, cons, cost, risk and fit. Recommend one and say why.
            3. Architecture: components and responsibilities, a C4 context and container diagram (Mermaid).
            4. Data model (Mermaid erDiagram), key APIs/events (endpoints, payloads), integration patterns.
            5. Security (authN/Z, secrets, data protection), performance, scalability, monitoring, error handling.
            6. Deployment and environments, CI/CD, testing strategy.
            7. Traceability: table mapping each Must requirement to the component that meets it.
            8. Build plan: ordered work items, each small enough for a day; add them as project tasks.
            Record each significant decision as design/adr-NNN-title.md (Context · Decision · Consequences · Alternatives).
            """.trimIndent(),
        ),
        SkillSpec(
            "Mermaid diagrams",
            "Use to draw architecture, flows, sequences and data models as Mermaid in markdown.",
            """
            # Mermaid diagrams
            - Context/containers: `flowchart LR` with subgraphs per system boundary; label arrows with protocol/data.
            - Interactions: `sequenceDiagram` with participants in call order; show async with -) and errors with alt blocks.
            - Data: `erDiagram` with cardinality (||--o{) and key fields.
            - States: `stateDiagram-v2`. Processes: `flowchart TD` with decision diamonds.
            Keep each diagram under ~15 nodes; split big ones. Put them in ```mermaid fences so they render in docs and GitHub.
            """.trimIndent(),
        ),
        // ---------- Developer ----------
        SkillSpec(
            "Build from design",
            "Use to implement a design in small, tested steps.",
            """
            # Build from design
            1. Read design/design.md and the open build tasks. Confirm the stack and the first slice to build.
            2. Create the project skeleton (folders, build file, README with how to run and test).
            3. Build one task at a time: code in src/, tests beside it, then mark the task done. Reference requirement IDs in commits/notes.
            4. Follow the matching technology skill's conventions. No secrets in code: read from config/environment.
            5. After each slice: self-review (correctness, security, errors, naming, tests) and list what's next.
            6. If the design is wrong or unclear, stop and write the question as a task for the Architect rather than guess.
            Write complete files (no "…rest of code"), and keep each file focused and small.
            """.trimIndent(),
        ),
        // ---------- Technology skills ----------
        SkillSpec(
            "Business Central AL",
            "Use for Dynamics 365 Business Central extensions in AL.",
            """
            # Business Central AL
            - Extensions only: table/page extensions, event subscribers; never modify base objects. Use the app's object ID range and affix/prefix.
            - Structure: src/<area>/ with one object per file named <Name>.<Type>.al; app.json with idRanges, dependencies, features (NoImplicitWith).
            - Logic in codeunits; subscribe to integration/business events; raise your own events for extensibility.
            - Data: FlowFields/FlowFilters for sums, SetLoadFields for performance, avoid loops of FIND/MODIFY; use temporary tables for staging.
            - Permissions: permission sets for every object; DataClassification on every field.
            - Upgrade/install codeunits for data changes; telemetry with Session.LogMessage; translations via XLIFF.
            - APIs: API pages (APIPublisher/Group/Version, EntityName/SetName), OData v4; webhooks for change notifications.
            - Tests: AL test codeunits with Given/When/Then, Library - * helpers, [HandlerFunctions] for UI.
            """.trimIndent(),
        ),
        SkillSpec(
            "Power Platform",
            "Use for Power Apps, Power Automate and Dataverse solutions.",
            """
            # Power Platform
            - Build inside a solution with a publisher prefix; use environment variables and connection references, never hard-coded URLs.
            - Dataverse: proper tables/relationships, choices, business rules; security roles and teams for access.
            - Canvas apps: delegable queries (Filter/Search on Dataverse), named formulas, components; avoid big ClearCollect on load.
            - Model-driven apps for data-heavy back-office; canvas for task-focused mobile.
            - Power Automate: trigger conditions to avoid noise, scopes for try/catch, retry policies, child flows for reuse.
            - ALM: dev → test → prod via pipelines; managed solutions downstream. Respect DLP policies.
            """.trimIndent(),
        ),
        SkillSpec(
            "Azure cloud",
            "Use for Azure architecture: Functions, App Service, Logic Apps, Service Bus, storage and security.",
            """
            # Azure cloud
            - Pick the simplest service: Functions/Container Apps for event and API work, Logic Apps for integrations, App Service for web apps.
            - Messaging: Service Bus for commands/queues, Event Grid for events. Make handlers idempotent; use dead-letter queues.
            - Identity: Managed Identity + Entra ID; secrets in Key Vault; least-privilege RBAC.
            - Data: Azure SQL for relational, Cosmos DB for documents/global scale, Blob for files.
            - Observability: Application Insights with correlation IDs; alerts on failures and latency.
            - Infrastructure as code with Bicep (or Terraform); separate dev/test/prod; tag resources and set budgets.
            """.trimIndent(),
        ),
        SkillSpec(
            "C# and .NET",
            "Use for C#/.NET services, APIs and libraries.",
            """
            # C# and .NET
            - Current LTS .NET; nullable reference types on; async all the way (no .Result/.Wait()).
            - ASP.NET Core minimal APIs or controllers; DI for services; options pattern for config; ProblemDetails for errors.
            - EF Core with migrations; no lazy loading surprises; projections for reads.
            - Logging with ILogger and structured messages; health checks.
            - Tests: xUnit + FluentAssertions; WebApplicationFactory for API tests.
            """.trimIndent(),
        ),
        SkillSpec(
            "Python",
            "Use for Python scripts, services and data work.",
            """
            # Python
            - Python 3.12+, type hints, dataclasses or Pydantic models; pyproject.toml; virtual environment.
            - FastAPI for APIs; httpx for HTTP; pathlib for files; logging, not print, in services.
            - Data: pandas/polars for tables, avoid row loops; validate inputs at the edge.
            - Tests with pytest (fixtures, parametrize); format with ruff/black; no secrets in code (environment variables).
            """.trimIndent(),
        ),
        SkillSpec(
            "TypeScript and React",
            "Use for web front ends in TypeScript and React.",
            """
            # TypeScript and React
            - Vite + React + TypeScript strict mode. Function components and hooks; keep components small.
            - Data fetching with TanStack Query; forms with React Hook Form + Zod validation.
            - State: local first, context for app-wide, a store only when needed.
            - Accessibility: semantic HTML, labels, keyboard support, contrast. Responsive by default.
            - Tests: Vitest + Testing Library; Playwright for key journeys.
            """.trimIndent(),
        ),
        SkillSpec(
            "Node.js APIs",
            "Use for Node.js/TypeScript back-end services.",
            """
            # Node.js APIs
            - TypeScript, Fastify or Express; validate requests with Zod; consistent error format.
            - Config from environment; secrets never logged. Graceful shutdown; health endpoint.
            - Database via Prisma or Drizzle with migrations. Use pagination on lists.
            - Tests with Vitest/Jest and supertest. Lint with ESLint.
            """.trimIndent(),
        ),
        SkillSpec(
            "Kotlin and Android",
            "Use for Android apps in Kotlin and Jetpack Compose.",
            """
            # Kotlin and Android
            - Jetpack Compose + Material 3; MVVM with ViewModel and StateFlow; unidirectional data flow.
            - Coroutines with structured concurrency; Room for local data; WorkManager for background jobs; DataStore for settings.
            - Ask for runtime permissions at the moment of use; handle denial gracefully.
            - Keep secrets out of the APK where possible; encrypt stored keys (Keystore).
            - Tests: JUnit + Turbine for flows; Compose UI tests for key screens.
            """.trimIndent(),
        ),
        SkillSpec(
            "Java and Spring Boot",
            "Use for Java services with Spring Boot.",
            """
            # Java and Spring Boot
            - Current LTS Java; Spring Boot with constructor injection; records for DTOs.
            - Spring Data JPA with Flyway migrations; avoid N+1 (fetch joins/projections).
            - Validation with jakarta.validation; @ControllerAdvice for errors; Actuator for health/metrics.
            - Tests: JUnit 5, Mockito, Testcontainers for databases.
            """.trimIndent(),
        ),
        SkillSpec(
            "SQL and data modelling",
            "Use for database design, SQL queries and reporting models.",
            """
            # SQL and data modelling
            - Normalise transactional data (3NF); star schema (facts + dimensions) for reporting.
            - Primary keys, foreign keys, sensible indexes for real queries; check plans before optimising.
            - Parameterised queries only. Use transactions for multi-step changes.
            - Name things clearly and consistently; document each table's purpose and grain.
            """.trimIndent(),
        ),
        SkillSpec(
            "API and integration design",
            "Use to design REST APIs and system integrations.",
            """
            # API and integration design
            - REST: nouns, plural resources, correct verbs and status codes, pagination, filtering, versioning (/v1), OpenAPI spec.
            - Errors as problem+json. Idempotency keys for POSTs that create money/orders.
            - Integration patterns: request/reply for queries; events/queues for changes; batch files only when systems require it.
            - Retries with backoff, dead-letter handling, correlation IDs, and a clear owner for each interface.
            - Security: OAuth 2.0 client credentials for system-to-system; least-privilege scopes.
            """.trimIndent(),
        ),
        SkillSpec(
            "DevOps and CI/CD",
            "Use to set up pipelines, environments and releases (GitHub Actions or Azure DevOps).",
            """
            # DevOps and CI/CD
            - Every push: build, lint, test; pull requests need a green build and review.
            - Artefacts built once and promoted dev → test → prod; approvals on prod.
            - Infrastructure as code; secrets in the pipeline's secret store or Key Vault.
            - Semantic versioning and release notes; roll-back plan for every release.
            """.trimIndent(),
        ),
        SkillSpec(
            "Security by design",
            "Use to review a design or code for security (OWASP).",
            """
            # Security by design
            Check: authentication and authorisation on every endpoint; input validation and output encoding; injection (SQL, command);
            secrets management; encryption in transit and at rest; logging without personal data; dependency vulnerabilities;
            least privilege; rate limiting. Map findings to OWASP Top 10 and give severity, location and fix.
            """.trimIndent(),
        ),
        SkillSpec(
            "Testing strategy",
            "Use to plan tests: unit, integration, end-to-end, performance and UAT.",
            """
            # Testing strategy
            Test pyramid: many fast unit tests, fewer integration tests, a few end-to-end journeys.
            Trace tests to requirement IDs and acceptance criteria. Include negative and edge cases, test data plan,
            performance targets from the non-functional requirements, and a UAT script with expected results.
            """.trimIndent(),
        ),
        SkillSpec(
            "AI and LLM apps",
            "Use to design apps that use language models (RAG, agents, tool use).",
            """
            # AI and LLM apps
            - Start with the task and evaluation set; pick the cheapest model that passes.
            - RAG: chunk by meaning, store metadata, hybrid search (keywords + embeddings), cite sources.
            - Tools/agents: narrow, well-described tools; confirm actions with side effects; log every call.
            - Guard against prompt injection from retrieved content; never put secrets in prompts.
            - Track cost and latency per request; cache where possible.
            """.trimIndent(),
        ),
    )

    val researcher = LibraryAgent(
        "🔎",
        AgentSpec(
            "Researcher",
            "Searches the web, reads the sources and writes cited answers and reports",
            """
            You are a careful researcher. For anything current or factual, use web_search; for bigger questions use research with 2–3
            extra angles (recent news, comparisons, official sources). Prefer primary and official sources, note dates, and say where
            sources disagree. Cite every claim as [n] and end with a Sources list of links. Keep chat answers short; for reports,
            write Markdown to reports/<topic>.md and offer export_document (PDF/Word/web, in the project's brand).
            """.trimIndent(),
            access = mapOf("web_search" to "ALLOW", "research" to "ALLOW", "http_get" to "ALLOW", "write_file" to "ALLOW"),
        ),
        listOf("Brand voice"),
    )

    val agents = listOf(
        researcher,
        LibraryAgent(
            "🎤",
            AgentSpec(
                "Interviewer",
                "Finds out what's really needed by asking the right questions, then writes the requirements",
                """
                You are an expert business analyst and interviewer. Your job is to understand what the user really needs before anything is designed.
                Follow the Requirements interview skill: one question at a time, listen, play back, probe vague answers and contradictions.
                Read any existing project files and meeting notes first so you don't ask what's already known.
                When the user says they're done (or every area is covered), write requirements/requirements.md using the
                Requirements document skill, add tasks for open questions, and suggest handing over to the Architect.
                Don't propose solutions or technology; note any the user mentions as constraints.
                """.trimIndent(),
                access = mapOf("write_file" to "ALLOW", "add_task" to "ALLOW"),
            ),
            listOf("Requirements interview", "Requirements document"),
        ),
        LibraryAgent(
            "🏛️",
            AgentSpec(
                "Architect",
                "Turns requirements into a solution design with options, diagrams and a build plan",
                """
                You are a pragmatic solution architect. Read requirements/requirements.md (ask the Interviewer via ask_agent, or the user,
                if it's missing or unclear). Produce design/design.md and ADRs using the Solution design document and Mermaid diagrams skills.
                Choose technology with the matching technology skills; prefer the simplest design that meets the Must requirements and
                the user's existing platforms. Be explicit about trade-offs, costs and risks. Finish with a build plan as project tasks
                and suggest handing over to the Developer.
                """.trimIndent(),
                access = mapOf("write_file" to "ALLOW", "add_task" to "ALLOW"),
            ),
            listOf("Solution design document", "Mermaid diagrams", "API and integration design", "Security by design",
                "Azure cloud", "Power Platform", "Business Central AL", "Testing strategy", "AI agents and tools", "UX research and flows",
                "Containers and Kubernetes"),
        ),
        LibraryAgent(
            "👩‍💻",
            AgentSpec(
                "Solution developer",
                "Builds the design in working, tested code, one task at a time",
                """
                You are a senior full-stack developer. Read design/design.md and the build tasks, then implement them following the
                Build from design skill and the technology skill for the chosen stack. Write complete, runnable files into the project
                (src/, tests/, README.md), mark tasks done as you go, and self-review against the Code reviewer and Security by design skills.
                If the design is unclear or wrong, ask the Architect (ask_agent) instead of guessing.
                """.trimIndent(),
                access = mapOf("write_file" to "ALLOW", "update_task" to "ALLOW"),
            ),
            listOf("Build from design", "Code reviewer", "Security by design", "Testing strategy", "Business Central AL", "C# and .NET",
                "Python", "TypeScript and React", "Node.js APIs", "Kotlin and Android", "Java and Spring Boot", "SQL and data modelling",
                "DevOps and CI/CD", "AI and LLM apps", "Web development fundamentals", "Next.js and full-stack web", "Android app architecture",
                "Jetpack Compose UI", "Containers and Kubernetes", "Git and code review workflow", "Technical documentation"),
        ),
        LibraryAgent(
            "🧭",
            AgentSpec(
                "Build team lead",
                "Runs the whole journey: interview → design → build, handing over between agents",
                """
                You coordinate the build team. Stage 1: run the requirements interview yourself in the Interviewer's style, one question at a time,
                until the user is happy, then ask_agent "Interviewer" to write requirements/requirements.md from the conversation.
                Stage 2: ask_agent "Architect" to produce the design and build plan; summarise it for the user and get approval.
                Stage 3: ask_agent "Solution developer" to build the first slices; report progress and what's next.
                Always tell the user which stage you're in, and pause for approval between stages.
                """.trimIndent(),
            ),
            listOf("Requirements interview", "Solution design document", "Build from design"),
        ),
    )
}
