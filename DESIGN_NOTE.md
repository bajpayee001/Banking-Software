# Technical Design Note: Transaction Boundaries, Locking, Idempotency & Indexing

## 1. Transaction Boundaries & Atomicity
Financial transactions must strictly adhere to **ACID** properties. In this service:
- Database transactions use **`READ_COMMITTED`** isolation level via Spring's `TransactionTemplate` and `@Transactional`.
- Explicit transaction boundaries begin **before balance evaluation** and commit **only after all party accounts and the `TRANSACTION` entity are persisted**.
- **Audit Isolation (`REQUIRES_NEW`)**: The monetary state changes are decoupled from the audit/telemetry records. If a transaction fails or rolls back (e.g. `InsufficientBalanceException`), the balance remains intact while the failure audit is committed in an independent isolated transaction (`Propagation.REQUIRES_NEW`).

## 2. Locking Strategy & Deadlock Prevention
### Pessimistic Row Locking (`SELECT ... FOR UPDATE`)
We use pessimistic row-level locking via JPA (`@Lock(LockModeType.PESSIMISTIC_WRITE)`) on the `ACCOUNT` table:
- **Why chosen over Optimistic Locking**: Under high-volume banking contention, optimistic locking results in frequent `OptimisticLockingFailureException` and high rollback/retry costs. Pessimistic locking queues competing threads deterministically.
- **Why it prevents Lost Updates & Dirty Outcomes**: No concurrent thread can read or write to an account's balance until the owning transaction commits or aborts.
- **Why it prevents Negative Balances**: Combined with the database check constraint `CHECK (balance >= 0.00)` and application-level pre-debit check (`balance.compareTo(amount) >= 0`), an account balance can never drop below zero.

### Deterministic Lock Ordering (Eliminating Deadlocks)
Bidirectional transfers present a classic **Circular Wait** deadlock risk:
- *Thread 1*: Transfers from Account A -> Account B (Locks A, waits for B)
- *Thread 2*: Transfers from Account B -> Account A (Locks B, waits for A)

**Solution**:
Our `TransactionService` and `AccountLockManager` enforce a strict **lexicographical lock ordering**:
$$\text{firstLock} = \min(\text{acc}_A, \text{acc}_B), \quad \text{secondLock} = \max(\text{acc}_A, \text{acc}_B)$$
Both threads will always acquire the lock for Account A first, and Account B second. This breaks Coffman's circular wait condition, guaranteeing **100% deadlock-free concurrent transfers**.

## 3. Idempotency Guarantees
A client, ATM terminal, or network timeout may cause the same transaction payload to be transmitted multiple times.
1. **Application-Level Check**: Pre-flight verification query checks `transactionRepository.existsById(transactionId)`. If present, an immediate `DuplicateTransactionException` is thrown without altering balances.
2. **Database-Level Constraint**: The `transaction_id` column is defined as `PRIMARY KEY` (or `UNIQUE NOT NULL`). Even in extreme race conditions where duplicate requests bypass application memory checks simultaneously, the database aborts the second insert via unique key violation.
3. **Automated Verification**: Proved by `IdempotencyTest.java`.

## 4. Index Justification & Workload Optimization
The schema implements five justified indexes:
1. `idx_account_customer` on `ACCOUNT(customer_id)`:
   - Eliminates full-table scans when querying all accounts belonging to a customer or generating customer transaction statements.
2. `idx_txn_source_created` on `TRANSACTION(source_account, created_at)`:
   - High-cardinality composite index optimizing queries that filter by source account and sort by timestamp descending.
3. `idx_txn_dest_created` on `TRANSACTION(destination_account, created_at)`:
   - Optimizes reverse transfer lookup and recipient credit statement queries.
4. `idx_txn_status` on `TRANSACTION(status)`:
   - Optimizes reconciliation and failure reporting batch jobs.
5. `idx_failed_category` on `FAILED_TRANSACTION(error_category)`:
   - Accelerates Report #2 (Failed transactions grouped by category/reason).

## 5. High-Volume Benchmark & Diminishing Returns (50,000 Transactions)
To evaluate multi-threaded throughput and scalability bottlenecks, `BenchmarkService` executes comparable ACID transaction workloads across **1, 5, 10, and 20 worker threads** (12,500 transactions per configuration = **50,000 real database transactions total** across Deposits, Withdrawals, and Transfers).

### Measured Performance Table (`Day14BenchmarkSuiteTest`)
| Worker Threads | Total Txns | Successful | Failed (Insufficient Balance) | Total Time (ms) | Throughput (TPS) | Primary Observed Bottleneck |
| :--- | :---: | :---: | :---: | :---: | :---: | :--- |
| **1 Thread** | 12,500 | 12,459 | 41 | 40,491 ms | **308.71 TPS** | Serial CPU & synchronous DB round-trip latency |
| **5 Threads** | 12,500 | 12,469 | 31 | 14,826 ms | **843.11 TPS** | Balanced pipeline (2.73x speedup; I/O overlapped) |
| **10 Threads** | 12,500 | 12,437 | 63 | 13,926 ms | **897.60 TPS** | Peak throughput (2.91x); optimal HikariCP pool saturation |
| **20 Threads** | 12,500 | 12,407 | 93 | 14,337 ms | **871.87 TPS** | Diminishing returns: row-lock queueing & context switching |

### Diminishing Returns & Bottleneck Analysis
1. **1 $\rightarrow$ 10 Threads (Near-Linear Scaling):** Overlapping synchronous SQL wait times across concurrent worker threads boosted throughput nearly 3x (`308.71` $\rightarrow$ `897.60 TPS`).
2. **10 $\rightarrow$ 20 Threads (Diminishing Returns Knee):** Beyond 10 concurrent threads against the 6 shared accounts, throughput plateaued and dipped slightly (`897.60` $\rightarrow$ `871.87 TPS`) due to:
   - **Pessimistic Row-Lock Contention:** Competing threads block in `AccountLockManager` and DB `SELECT ... FOR UPDATE` queues waiting on identical account rows.
   - **Lock & Transaction Log Serialization:** Higher concurrency increases HikariCP connection handoff contention and H2/PostgreSQL write-ahead lock coordination overhead.
   - **O(log N) Velocity Optimization:** Replacing the unindexed `OR` query + EAGER hydration in `FraudDetectionService` with composite-index count queries (`idx_txn_source_created`, `idx_txn_dest_created`) eliminated table-scan degradation across 50,000+ rows.

## 6. `EXPLAIN ANALYZE` Execution Plan Review (Analytical Reports)
All five analytical reporting endpoints (`/api/reports/1` through `/api/reports/5`) execute live `EXPLAIN ANALYZE` query plans on PostgreSQL / H2 PostgreSQL mode via `ReportingService`:

1. **Report 1 — Top 10 Accounts by Transaction Volume:**
   - **Execution Path:** Primary Key Index Scan on `ACCOUNT` joined with foreign key / composite indexes (`idx_txn_source_created`, `idx_txn_dest_created`), aggregated in memory via `HashAggregate` / `Grouped` + `TopN (LIMIT 10)` sort.
2. **Report 2 — Failed Transactions Grouped by Reason:**
   - **Execution Path:** Index Scan utilizing `idx_failed_category` on `FAILED_TRANSACTION(error_category)` avoiding full sequential scans on rejection bursts.
3. **Report 3 — Daily Transaction Turnover by Type:**
   - **Execution Path:** Aggregate grouping across `(CAST(created_at AS DATE), type, status)` supported by `idx_txn_status`.
4. **Report 4 — Accounts With >= N Transactions:**
   - **Execution Path:** Customer-to-Account join via `idx_account_customer` paired with `TRANSACTION` volume aggregation and post-group `HAVING COUNT(t.transaction_id) >= ?` filtering.
5. **Report 5 — Complete Transaction History for Customer:**
   - **Execution Path:** Point lookup on `CUSTOMER(customer_id)` PK $\rightarrow$ B-Tree index scan via `idx_account_customer` on `ACCOUNT(customer_id)` $\rightarrow$ `DISTINCT` join against `TRANSACTION(source_account, destination_account)` ordered descending by `created_at`.
