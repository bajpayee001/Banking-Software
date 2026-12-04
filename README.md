# Multi-Threaded Banking Transaction Processing System

A high-volume, reliable transaction processing engine engineered with **Java 17+ (and Java 21 LTS)**, Spring Boot, Spring Data JPA, HikariCP, and deterministic concurrency control. Backed by PostgreSQL (or embedded H2 in PostgreSQL compatibility mode for zero-configuration execution), featuring an executive Web UI and an autonomous AI Customer Support Assistant.

---

## 🏛️ System Architecture

```mermaid
flowchart TD
    Client["Client / Web UI / Simulator / API"] -->|HTTP / JSON| Controller["REST Controllers & Chatbot"]
    Controller --> BoundedPool["Bounded Thread Pool (ExecutorService)"]
    BoundedPool --> Val["Validation Gate (Active, Amount > 0, Exists)"]
    Val --> Idemp["Idempotency Check (Unique Txn ID)"]
    Idemp --> DetLock["Deterministic Lock Ordering (min(A,B) -> max(A,B))"]
    DetLock --> RowLock["Pessimistic Row Lock (SELECT ... FOR UPDATE)"]
    RowLock --> MoneyOp["Apply Debit / Credit / Balance Check"]
    MoneyOp --> Commit["Database Commit (ACID Boundary)"]
    Commit --> Audit["Audit Record (TRANSACTION_AUDIT)"]
    MoneyOp -.->|Insufficient Funds / Inactive| Rollback["Monetary Rollback + Isolated FAILED_TRANSACTION"]
```

---

## 📊 Entity-Relationship (ER) Diagram

```mermaid
erDiagram
    CUSTOMER ||--o{ ACCOUNT : "owns"
    CUSTOMER ||--o{ APP_USER : "authenticates"
    ACCOUNT ||--o{ TRANSACTION : "source_account"
    ACCOUNT ||--o{ TRANSACTION : "destination_account"
    TRANSACTION ||--o{ TRANSACTION_AUDIT : "generates"
    TRANSACTION ||--o{ FAILED_TRANSACTION : "records"

    CUSTOMER {
        varchar customer_id PK
        varchar first_name
        varchar last_name
        varchar email UK
        varchar phone
        timestamp created_at
    }

    APP_USER {
        varchar user_id PK
        varchar username UK
        varchar email UK
        varchar password
        varchar role "ROLE_USER, ROLE_ADMIN"
        varchar customer_id FK
        boolean two_factor_enabled
        varchar two_factor_secret
        timestamp created_at
        timestamp updated_at
    }

    ACCOUNT {
        varchar account_id PK
        varchar customer_id FK
        varchar account_number UK
        decimal balance "CHECK >= 0.00"
        varchar status "ACTIVE, FROZEN, CLOSED"
        varchar currency
        timestamp created_at
        timestamp updated_at
    }

    TRANSACTION {
        varchar transaction_id PK
        varchar source_account FK
        varchar destination_account FK
        decimal amount "CHECK > 0.00"
        varchar type "DEPOSIT, WITHDRAWAL, TRANSFER"
        varchar status "SUCCESS, FAILED, REJECTED"
        timestamp created_at
    }

    TRANSACTION_AUDIT {
        bigint audit_id PK
        varchar transaction_id
        varchar operation_type
        varchar thread_name
        bigint duration_ms
        varchar status
        timestamp recorded_at
    }

    FAILED_TRANSACTION {
        bigint failure_id PK
        varchar transaction_id
        varchar error_category
        varchar error_code
        varchar failure_reason
        timestamp failed_at
    }
```

---


## 🚀 Quick Start (Zero-Friction Setup)

### Prerequisites
- **Java 17+** (tested with OpenJDK 21 LTS)
- **Gradle 8.x+** or **Maven 3.9+** (uses embedded H2 in PostgreSQL mode by default; zero external DB required)

### Run the Application
```bash
# Option 1: Using Gradle
gradle bootRun

# Option 2: Using Maven
mvn spring-boot:run
```
Open your browser to: **http://localhost:8085**

### Demo Portal Accounts
| Role | Username | Password | Scope & Access |
| :--- | :--- | :--- | :--- |
| **Customer** | `rahul_sharma` | `User@123` | User Portal, `ACC1001` (₹10,000) & `ACC1002` (₹50,000), Deposits/Transfers/2FA |
| **Customer** | `priya_patel` | `User@123` | User Portal, `ACC2001` & `ACC2004`, Deposits/Transfers/2FA |
| **Admin** | `admin` | `Admin@123` | Admin KPI Dashboard, Freeze/Unfreeze Governance, Concurrency Simulator, 50K Benchmark |

### Run Full Automated Test Suite
```bash
gradle test
# or: mvn test
```

### Optional PostgreSQL Production Profile
```bash
gradle bootRun --args="--spring.profiles.active=postgres"
```

---


## ⚡ Key Demonstration Scenarios

### 1. Mandatory Concurrency Scenario (Evaluation Gate)
- **Problem**: Account `ACC1001` has ₹10,000. Simultaneous withdrawals of ₹7,000 and ₹5,000 arrive concurrently from separate threads.
- **Requirement**: Both must **NOT** succeed. Exactly one must succeed, leaving a valid non-negative balance (₹3,000 or ₹5,000). The other must be rejected with `InsufficientBalanceException`.
- **How to test**:
  - In the Web UI (`admin`): Open **⚡ Concurrency Simulator** and click **Fire Simultaneous Concurrency Test Now**.
  - Automated Test: `gradle test --tests com.bank.transaction.MandatoryConcurrencyTest` (`src/test/java/com/bank/transaction/MandatoryConcurrencyTest.java`).

### 2. Idempotency Test
- Repeating a request with the same `transactionId` is rejected with `DuplicateTransactionException` without updating balances a second time (even when racing concurrently across different accounts).
- Automated tests: `IdempotencyTest.java` & `BoundaryAndSimultaneousRaceTest.java`.

### 3. Deadlock-Free Bidirectional & Multi-Account Transfers
- Thread 1 transfers ₹100 from `ACC1001` -> `ACC2004`, while Thread 2 simultaneously transfers ₹100 from `ACC2004` -> `ACC1001`.
- Deterministic locking order (`min(accA, accB)` -> `max(accA, accB)`) eliminates circular wait deadlocks completely across 2-party transfers and N-way transfer rings.
- Automated tests: `TransferDeadlockTest.java` & UI Bidirectional Deadlock Probe (`#tab-concurrency`).

### 4. 50,000+ Transaction Performance Benchmark
- Sign in as `admin`, open **🚀 50,000+ Benchmark**, select workload (`1,000` to `50,000`), and click **Run Performance Test Suite**.
- Benchmarks **1, 5, 10, and 20 worker threads** (`12,500` txns each = `50,000` total in `Day14BenchmarkSuiteTest`):
  - **1 Thread:** `304.91 TPS` (`40,996 ms`) — serial CPU / I/O latency bound
  - **5 Threads:** `1,012.80 TPS` (`12,342 ms`) — balanced concurrency pipeline
  - **10 Threads:** `1,105.22 TPS` (`11,310 ms`) — peak throughput / optimal HikariCP utilization
  - **20 Threads:** `879.11 TPS` (`14,219 ms`) — diminishing returns from pessimistic row-lock queueing & context switching

### 5. 5 SQL Analytical Reports with `EXPLAIN ANALYZE` Query Plans
- Navigate to **📊 SQL Reports & EXPLAIN** (`/api/reports/1` .. `/api/reports/5`) to review:
  1. Top 10 accounts by transaction volume
  2. Failed transactions grouped by reason
  3. Daily transaction amount by transaction type
  4. Accounts with more than N transactions
  5. Complete transaction history for a customer

### 6. AI Customer Support Chatbot, Fraud Engine & Real-Time WebSockets
- Real-time STOMP WebSocket push broadcasts committed events over `/topic/transactions`.
- Structured JSON logs with automatic PII/credential masking (`PiiDataSanitizer`, `logback-spring.xml`).
- Ask the **Banking AI Assistant** (`💬` widget):
  - *"What is the balance of ACC1001?"*
  - *"What is the status of TXN-INIT-001?"*
  - *"Why did my transaction fail?"*
  - *"How does concurrency prevent race conditions?"*

---

## 📂 Project Directory Structure

```
bank-transaction-system/
├── pom.xml                                   # Root Maven Configuration
├── build.gradle                              # Gradle Build Configuration
├── settings.gradle
├── DESIGN_NOTE.md                            # Locking, Concurrency, Benchmark & EXPLAIN Rationale
├── README.md                                 # Full Setup & Demonstration Guide
└── src/
    ├── main/
    │   ├── java/com/bank/transaction/
    │   │   ├── BankTransactionApplication.java
    │   │   ├── config/
    │   │   │   ├── AsyncThreadPoolConfig.java
    │   │   │   └── WebSocketConfig.java
    │   │   ├── controller/
    │   │   │   ├── AccountController.java
    │   │   │   ├── AdminController.java
    │   │   │   ├── AiOperationsController.java
    │   │   │   ├── AuthController.java
    │   │   │   ├── BenchmarkController.java
    │   │   │   ├── ChatbotController.java
    │   │   │   ├── ConcurrencyController.java
    │   │   │   ├── ReportController.java
    │   │   │   └── TransactionController.java
    │   │   ├── dto/                          # Transaction, Auth, Report, Benchmark & WS DTOs
    │   │   ├── exception/                    # Custom Banking Exceptions & GlobalExceptionHandler
    │   │   ├── logging/                      # PiiDataSanitizer & PiiMaskingConverter
    │   │   ├── model/                        # Customer, Account, User, Role, Transaction, Audit, FailedTransaction
    │   │   ├── repository/                   # Spring Data JPA Repositories & Locking Queries
    │   │   ├── security/                     # SecurityConfig, JwtTokenProvider, JwtAuthenticationFilter
    │   │   └── service/
    │   │       ├── ai/                       # FraudDetectionService, ContentionRouterService, AiSqlOptimizerService
    │   │       ├── AccountLockManager.java
    │   │       ├── AuditService.java
    │   │       ├── AuthService.java
    │   │       ├── BenchmarkService.java
    │   │       ├── ChatbotService.java
    │   │       ├── ConcurrencyEngine.java
    │   │       ├── ReportingService.java
    │   │       ├── TransactionBroadcastService.java
    │   │       ├── TransactionService.java
    │   │       ├── TwoFactorAuthService.java
    │   │       └── ValidationService.java
    │   └── resources/
    │       ├── application.yml
    │       ├── application-postgres.yml
    │       ├── logback-spring.xml
    │       ├── db/
    │       │   ├── schema.sql
    │       │   └── seed.sql
    │       └── static/
    │           ├── index.html
    │           ├── css/styles.css
    │           └── js/app.js
    └── test/
        └── java/com/bank/transaction/
            ├── Day1FoundationTest.java through Day7AuditAndFailureIsolationTest.java
            ├── TransferDeadlockTest.java
            ├── MandatoryConcurrencyTest.java
            ├── IdempotencyTest.java
            ├── BoundaryAndSimultaneousRaceTest.java
            └── Day10OptimizationAndFraudTest.java through Day15ReportsAndAcceptanceTest.java
```
