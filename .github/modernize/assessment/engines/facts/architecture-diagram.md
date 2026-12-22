# Architecture Diagram

These diagrams show how Spring routes chat, hints, reviews and grading requests.
For provider order, model changes and the grading response contract, see the [AI model guide](../../../../../docs/ai/ai-model-architecture.md).

## Application Architecture

<!-- mermaid-checked: no \n, no em-dash/en-dash, no {} in labels, subgraphs are id["label"], arrows are -->|"label"|, all subgraphs closed by end, ids unique -->
```mermaid
flowchart TD
    subgraph Entry["Entry points"]
        Browser["Pages and Thymeleaf AI queue"]
        Timer["Spring scheduler"]
    end
    subgraph App["Spring Boot"]
        Web["Spring MVC and Spring Security"]
        Features["Grading HUB and other AI features"]
        Route["Text generation router"]
        Cloud["Cloud client"]
        House["House client"]
    end
    subgraph Data["Persistence"]
        Store[("SQLite or MySQL")]
    end
    subgraph Providers["Model services"]
        Gemini["Gemini"]
        Groq["Groq"]
        OCS["OCS Intelligence or selected house server"]
    end
    Browser -->|"HTTP"| Web
    Web -->|"Authenticated action"| Features
    Timer -->|"School work"| Features
    Features -->|"Prompt and answer check"| Route
    Features -->|"Record accepted grade via JPA"| Store
    Route -->|"Personal key lookup via JDBC"| Store
    Route -->|"Personal or system"| Cloud
    Route -->|"House"| House
    House -->|"Saved settings via JDBC"| Store
    Cloud -->|"Generate content"| Gemini
    Cloud -->|"Chat completions"| Groq
    House -->|"Primary then optional backup"| OCS
```

### Technology Stack Summary

| Layer | Technology | Version | Purpose |
| --- | --- | --- | --- |
| Web | Spring MVC, Security, Thymeleaf | Spring Boot 3.5.0 | Authenticate users and expose grading and settings |
| Services | Java HTTP client, Jackson | Java 21, Boot-managed Jackson | Send requests and parse provider replies |
| Storage | Spring JDBC and Spring Data JPA | Boot-managed | Read credentials and settings; record grades |

### Data Storage & External Services

`ai_connections` holds encrypted personal keys by person and provider. `ai_house_settings`
holds school overrides, including an encrypted key if saved. Deployment settings supply
defaults and shared credentials. The house server and cloud providers return answers;
only Spring writes a grade.

### Key Architectural Decisions

- The branches are alternatives, not concurrent requests. The first accepted answer wins.
- A live requester makes personal keys eligible. A scheduled job never reads them.
- Both house models use one server. A connection failure skips that server, not just one model.

## Component Relationships

The two HTTP clients sit at the same level. The arrows show dependencies, not attempt order.
The inventory below expands the entry points and grade-writing path.

<!-- mermaid-checked: no \n, no em-dash/en-dash, no {} in labels, subgraphs are id["label"], arrows are -->|"label"|, all subgraphs closed by end, ids unique -->
```mermaid
flowchart LR
    subgraph Calls["Grading HUB"]
        Submission["AI Regrade"]
        Batch["Queue worker"]
        Admin["Admin tests"]
    end
    subgraph Logic["Business logic"]
        Router["AiGradingRouter"]
        Check["AiRubricAssessment"]
    end
    subgraph Clients["HTTP clients"]
        CloudClient["AiProviderClient"]
        HouseClient["AiHouseModelClient"]
    end
    subgraph Settings["Key and settings access"]
        Personal["AiConnectionService"]
        Presets["AiHouseSettingsRepository"]
        Cipher["AiKeyCipher"]
    end
    Submission -->|"Requester"| Router
    Batch -->|"No requester"| Router
    Router -->|"Grading callback"| Check
    Router -->|"Personal keys"| Personal
    Router -->|"Gemini or Groq"| CloudClient
    Router -->|"House"| HouseClient
    Admin -->|"House only"| HouseClient
    HouseClient --> Presets
    Cipher -.->|"Stored keys"| Personal
    Cipher -.->|"Saved key"| Presets
```

### Component Inventory

| Component | Layer | Type | Responsibility |
| --- | --- | --- | --- |
| `AssignmentSubmissionAPIController`, `AssignmentAiRegradeService` | Entry | Controller, service | Personal first for individual actions, school first for dashboard batches, no requester for server queues |
| `NightGradingApiRestController` | Entry | Controller | Restrict house changes and direct tests to admins |
| `SubmissionAiGrader`, `SubmissionGradingService` | Grading | Services | Separate remote calls from revision-checked writes |
| `AssignmentAiGradingService`, `AiRubricAssessment` | Grading | Service, record | Build the prompt, validate each answer and apply server weights |
| `AiGradingRouter` | Routing | Service | Order attempts, skip ineligible steps and log the route |
| `AiProviderClient`, `AiHouseModelClient`, `AiAnswer` | HTTP | Services, parser | Translate protocol-specific requests and extract answer text |
| `AiConnectionService`, `AiConnectionRepository` | Credentials | Service, repository | Resolve the acting user's provider key |
| `AiHouseSettingsRepository`, `AiKeyCipher` | Settings | Repository, encryption helper | Resolve server settings and protect stored credentials |
