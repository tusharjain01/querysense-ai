# QuerySense AI — documentation index

Start with the [local setup guide](../README.md), the root `AGENTS.md`, and the implementation plan. The [progress log](PROGRESS.md) records which parts of the specifications are implemented and verified.

| Document | Purpose |
|---|---|
| [PROJECT_REQUIREMENTS](PROJECT_REQUIREMENTS.md) | Scope and acceptance criteria |
| [IMPLEMENTATION_PLAN](IMPLEMENTATION_PLAN.md) | Ordered Codex tasks and verification gates |
| [ARCHITECTURE](ARCHITECTURE.md) | Modules, state and data flow |
| [DATABASE_DESIGN](DATABASE_DESIGN.md) | Schema, roles, fixtures |
| [SEMANTIC_LAYER](SEMANTIC_LAYER.md) | Metrics and join correctness |
| [AI_INTEGRATION](AI_INTEGRATION.md) | Provider, prompts, structured outputs |
| [CLARIFICATION_ENGINE](CLARIFICATION_ENGINE.md) | Core algorithm and examples |
| [API_CONTRACT](API_CONTRACT.md) | REST routes and payloads |
| [SECURITY_DESIGN](SECURITY_DESIGN.md) | Threat model and controls |
| [FRONTEND_DESIGN](FRONTEND_DESIGN.md) | Screens, components and state |
| [TESTING_EVALUATION](TESTING_EVALUATION.md) | Test strategy and benchmark |
| [DEPLOYMENT](DEPLOYMENT.md) | Local startup, CI and operations |
| [DEMO_GUIDE](DEMO_GUIDE.md) | Portfolio walkthrough |
| [PROGRESS](PROGRESS.md) | Phase status and evidence |
| [Decisions](decisions/README.md) | Architecture decision records |

When specifications conflict, prioritize SECURITY_DESIGN, then API_CONTRACT for wire formats, SEMANTIC_LAYER for business meaning, and record changes in an ADR. Model availability, dependency compatibility and actual accuracy must be verified during implementation.
