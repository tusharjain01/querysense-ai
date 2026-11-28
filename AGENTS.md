v# AGENTS.md — QuerySense AI

## Project objective

Develop a production-oriented full-stack Text-to-SQL application with an intelligent clarification engine. The application is a personal portfolio project for a Java Spring Boot backend engineer.

The primary objective is to demonstrate backend engineering, system design, AI integration, database security, clean architecture and automated testing.

## Technology stack

Backend:
- Java 21
- Spring Boot
- Spring AI
- Maven
- PostgreSQL
- Redis
- Spring Data JPA
- Spring JDBC
- Spring Security
- Versioned PostgreSQL schema scripts
- JSqlParser
- Resilience4j
- JUnit, Mockito and Testcontainers

Frontend:
- React
- TypeScript
- Vite
- Tailwind CSS
- shadcn/ui
- React Router
- TanStack Query
- Zustand
- Axios
- Recharts
- TanStack Table
- Vitest and Playwright

Infrastructure:
- Docker
- Docker Compose
- GitHub Actions
- Nginx

## Architectural rules

1. Use modular monolith architecture.
2. Organize backend packages by business feature.
3. Keep controllers thin and business logic in services.
4. Use constructor-based dependency injection.
5. Use Java records for immutable DTOs where appropriate.
6. Do not expose JPA entities directly through REST APIs.
7. Use interfaces where multiple implementations or external integrations are expected.
8. Follow SOLID principles without unnecessary abstractions.
9. Keep database schema changes in versioned SQL scripts and apply them explicitly.
10. Use separate data sources for application metadata and analytics queries.
11. Keep LLM providers behind a provider-independent gateway.
12. Use typed structured outputs for LLM-generated intent.
13. Treat every LLM response as untrusted input.
14. Do not execute generated SQL without validation.
15. Enforce least-privilege database permissions.
16. Never expose API keys or database credentials to the frontend.
17. Do not introduce microservices, Kafka, Kubernetes or vector databases unless explicitly required in a later phase.

## Coding standards

- Use meaningful class, method and variable names.
- Avoid duplicated logic.
- Avoid unnecessary design patterns.
- Use Bean Validation for API request validation.
- Implement centralized exception handling.
- Use structured logging.
- Never log secrets or sensitive query results.
- Make all external service timeouts configurable.
- Use bounded retries for transient failures.
- Maintain consistent API response contracts.
- Use strict TypeScript configuration.
- Avoid the TypeScript any type unless documented and justified.
- Build reusable and accessible frontend components.

## Security requirements

- Allow only approved read-only analytics queries.
- Parse and inspect the complete SQL AST.
- Reject unapproved tables, columns, functions and query constructs.
- Bind query values as JDBC parameters.
- Enforce database-level read-only permissions, result limits and execution timeouts.
- Verify conversation ownership for every session-related API.
- Implement authentication, authorization and rate limiting.
- Prevent prompt injection from bypassing application-level controls.
- Use synthetic data only.

## Development workflow

Before implementing a phase:

1. Inspect the existing repository.
2. Read AGENTS.md and the project documentation.
3. Identify affected files and dependencies.
4. Explain the implementation plan.
5. Implement only the requested phase.
6. Add or update automated tests.
7. Run applicable build, lint and test commands.
8. Fix discovered failures.
9. Update documentation and implementation progress.

After completing each phase, report:
- Features implemented.
- Important architectural decisions.
- Files created or modified.
- Commands executed.
- Actual test and build results.
- Known limitations or unfinished work.
- Instructions to run and manually verify the feature.

Never claim that tests passed unless they were actually executed successfully.

Do not silently remove existing features or skip failing tests.

Do not proceed to the next phase without an explicit request.

## Definition of done

A feature is complete only when its implementation, error handling, tests, security considerations and documentation are present and the relevant verification commands have been executed.

Prefer a smaller working implementation over a large incomplete application.