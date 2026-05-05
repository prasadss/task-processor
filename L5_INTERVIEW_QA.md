# L5 Engineer Interview Q&A — Task Processor

Design decision questions and answers based on the `task-processor` distributed async task processing system.

---

## Table of Contents

**Java Concurrency**
- [Optimistic vs. Pessimistic Locking — when to use each?](#optimistic-vs-pessimistic-locking--when-to-use-each)
- [How do you handle race conditions in a distributed task processor?](#how-do-you-handle-race-conditions-in-a-distributed-task-processor)
- [HashMap vs ConcurrentHashMap](#hashmap-vs-concurrenthashmap)
- [Java Memory Model and Thread Visibility](#java-memory-model-and-thread-visibility)

**Threads**
- [Thread pools — types and when to use each](#thread-pools--types-and-when-to-use-each)
- [Virtual threads (Java 21) — how they work and pitfalls](#virtual-threads-java-21--how-they-work-and-pitfalls)
- [synchronized vs ReentrantLock vs StampedLock](#synchronized-vs-reentrantlock-vs-stampedlock)
- [How does a deadlock happen and how do you prevent it?](#how-does-a-deadlock-happen-and-how-do-you-prevent-it)
- [ThreadLocal — use cases and dangers](#threadlocal--use-cases-and-dangers)
- [CompletableFuture — async task chaining](#completablefuture--async-task-chaining)
- [CountDownLatch vs CyclicBarrier vs Semaphore](#countdownlatch-vs-cyclicbarrier-vs-semaphore)
- [What is thread starvation and livelock?](#what-is-thread-starvation-and-livelock)

**API / Endpoint Design**
- [Why did you choose this endpoint structure?](#why-did-you-choose-this-endpoint-structure)
- [How would you version this REST API?](#how-would-you-version-this-rest-api)
- [How do you handle error responses and validation?](#how-do-you-handle-error-responses-and-validation)

**Database**
- [Database indexing — how and when to use it?](#database-indexing--how-and-when-to-use-it)
- [Optimistic vs. pessimistic locking at the DB level](#optimistic-vs-pessimistic-locking-at-the-db-level)
- [SQL query optimization](#sql-query-optimization)

**System Design**
- [How would you scale this task processor?](#how-would-you-scale-this-task-processor)
- [How would you handle high-throughput task submission at scale?](#how-would-you-handle-high-throughput-task-submission-at-scale)

**Distributed Systems & Architecture**
- [Q1. Two SQS queues failure modes vs single-queue](#q1-two-sqs-queues-failure-modes-vs-single-queue)
- [Q2. DynamoDB item size limit with large JsonNode payloads](#q2-dynamodb-item-size-limit-with-large-jsonnode-payloads)
- [Q3. Worker crashes — exactly-once semantics](#q3-worker-crashes-after-processing-but-before-sending-taskresultmessage--exactly-once-semantics)
- [Q4. Polling redesign to WebSockets / SSE](#q4-polling-redesign-to-websockets--sse)
- [Q5. SQS visibility timeout and duplicate processing](#q5-sqs-visibility-timeout-and-duplicate-processing)
- [Q6. DynamoDB write + SQS send — Outbox Pattern](#q6-dynamodb-write--sqs-send--making-it-atomic-outbox-pattern)

**Data Modeling & Schema Evolution**
- [Q7. Deployment ordering risk when adding TaskType.SEND_EMAIL](#q7-deployment-ordering-risk-when-adding-tasktypesendemail)
- [Q8. Schema evolution — adding required `priority` field without downtime](#q8-schema-evolution--adding-required-priority-field-without-downtime)
- [Q9. Querying tasks by creation time — DynamoDB index design](#q9-querying-tasks-by-creation-time--dynamodb-index-design)

**Operational & Scalability**
- [Q10. Preventing double-processing — DynamoDB conditional writes](#q10-preventing-double-processing--dynamodb-conditional-writes)
- [Q11. On-call debugging — task completion rate drops from 98% to 60%](#q11-on-call-debugging--task-completion-rate-drops-from-98-to-60)
- [Q12. Structured error model for TaskResultMessage](#q12-structured-error-model-for-taskresultmessage)

**Code & Design Quality**
- [Q13. @Data on TaskEntity — equals/hashCode danger](#q13-data-on-taskentity--equalshashcode-danger)
- [Q14. Extensible task types with compile-time validation](#q14-extensible-task-types-with-compile-time-validation--without-changing-shared-api)
- [Q15. Idempotency on POST /tasks — where to enforce it](#q15-idempotency-on-post-tasks--where-to-enforce-it)

**Bonus**
- [Q16. What breaks first at 10,000 task submissions/second](#q16-what-breaks-first-at-10000-task-submissionssecond)

---

## Java Concurrency

### Optimistic vs. Pessimistic Locking — when to use each?

**Optimistic locking** assumes conflicts are rare. No lock is held — you read, do work, then write with a condition: "only commit if nothing changed since I read."

**Pessimistic locking** assumes conflicts are likely. You acquire a lock before reading, block all other readers/writers, then release after writing.

**In this task processor:**

The worker uses optimistic locking via DynamoDB conditional writes:
```java
// Claim a task — only succeeds if still PENDING
conditionExpression("#s = :pending")
```
No lock is held between the SQS message receipt and the DynamoDB write. If two workers race, one gets `ConditionalCheckFailedException` and backs off. This works because:
- Task processing is infrequent per `taskId`
- Contention is low — each message is typically only picked up once
- Lock overhead would be wasted on the 99% non-contention case

**Use pessimistic when:**
- Contention is high and retries are expensive
- You cannot afford to redo work on conflict (e.g., sending an email — you can't "undo" it before retrying)
- Long read-modify-write cycles where you need a consistent view throughout

**Use optimistic when:**
- Conflicts are rare (most distributed systems)
- Work is cheap to retry
- You want maximum read throughput (no blocking reads)

---

### How do you handle race conditions in a distributed task processor?

Three race conditions exist in this system and each needs a different fix:

**Race 1 — Two workers pick up the same task (SQS visibility timeout race)**
```
Fix: Conditional write on status transition
UPDATE task SET status = PROCESSING WHERE status = PENDING
```
Only one worker wins. The other gets `ConditionalCheckFailedException` → discards the message.

**Race 2 — Worker crashes mid-processing, task reprocessed**
```java
// Fix: Idempotent processing logic
if (task.getStatus() == COMPLETED) return; // already done, skip
```
Combined with the conditional write — if status is already `COMPLETED`, the condition `WHERE status = PROCESSING` fails and the duplicate write is rejected.

**Race 3 — Manager writes TaskEntity then crashes before sending to SQS**
```
Fix: Outbox pattern — DynamoDB transaction writes both TaskEntity and OutboxRecord atomically.
A separate poller publishes to SQS and deletes OutboxRecord.
```
The two-phase write (DB + SQS) is never atomic without this pattern.

---

### HashMap vs ConcurrentHashMap

| | `HashMap` | `ConcurrentHashMap` |
|---|---|---|
| Thread safety | None — concurrent modification causes `ConcurrentModificationException` or infinite loops | Full — safe for concurrent reads and writes |
| Locking | None | Segment-level locking (Java 8+: CAS + synchronized on bucket level only) |
| Null keys/values | Allows one null key, null values | Neither null key nor null value allowed |
| Performance (single thread) | Faster — no synchronization overhead | Slightly slower |
| Performance (multi-thread) | Dangerous — data corruption | Designed for it — reads are lock-free |
| `putIfAbsent` / `computeIfAbsent` | Not atomic | Atomic — critical for idempotency patterns |

**In this task processor context:**

If task-manager holds an in-memory map of `taskId → SseEmitter` for SSE push notifications, it must be a `ConcurrentHashMap` — HTTP request threads write to it while the results-queue listener thread reads from it:

```java
// WRONG — multiple threads access this
private Map<String, SseEmitter> emitters = new HashMap<>();

// CORRECT
private Map<String, SseEmitter> emitters = new ConcurrentHashMap<>();

// Atomic check-and-insert — only ConcurrentHashMap does this safely
emitters.computeIfAbsent(taskId, id -> new SseEmitter(30_000L));
```

---

### Java Memory Model and Thread Visibility

The JMM defines when writes by one thread are **visible** to reads by another. Without synchronization, the JVM and CPU are free to reorder instructions and cache values in registers — another thread may never see the updated value.

**The visibility problem:**
```java
boolean taskComplete = false;  // not volatile

// Thread A (worker):
processTask();
taskComplete = true;  // may be cached in CPU register, never flushed to main memory

// Thread B (manager):
while (!taskComplete) {}  // may read stale cached value forever — infinite loop
```

**Fixes ranked by cost:**

1. **`volatile`** — guarantees visibility. Does NOT guarantee atomicity for compound operations like `i++`.
```java
volatile boolean taskComplete = false;
```

2. **`synchronized`** — establishes a happens-before relationship. Everything before the lock release is visible to the thread that acquires the lock next.

3. **`java.util.concurrent` classes** — `AtomicBoolean`, `AtomicInteger`, `ConcurrentHashMap` all have built-in happens-before guarantees. Prefer these over raw `volatile`/`synchronized`.

4. **`Executors` / thread pools** — submitting a task to an `ExecutorService` establishes happens-before between the submit and the task execution. Safe by design.

**In this system:** Java 21 virtual threads share the same JMM rules. A virtual thread pinned to a carrier thread during a blocking SQS call still requires proper synchronization on shared mutable state.

---

## Threads

### Thread pools — types and when to use each

Java's `Executors` factory provides four thread pool types, each with a different concurrency model:

| Pool | Factory method | Behaviour |
|---|---|---|
| Fixed | `newFixedThreadPool(n)` | Exactly `n` threads. Excess tasks queue indefinitely. |
| Cached | `newCachedThreadPool()` | Unbounded threads, idle threads reused within 60s. |
| Single | `newSingleThreadExecutor()` | One thread, ordered execution. |
| Scheduled | `newScheduledThreadPool(n)` | Fixed pool + delayed/periodic execution. |
| ForkJoin | `ForkJoinPool.commonPool()` | Work-stealing. Best for recursive divide-and-conquer. |

**In this task processor:**

The task-worker consumes SQS messages. Each message triggers I/O (DynamoDB read/write + external currency API call). The right pool depends on task type:

```java
// CPU-bound (CALCULATE_INTEREST): fix threads to core count — more threads = context-switch overhead
ExecutorService cpuPool = Executors.newFixedThreadPool(
    Runtime.getRuntime().availableProcessors()
);

// I/O-bound (CONVERT_CURRENCY): threads spend most time waiting on network
// Fixed pool with higher count, or use virtual threads (Java 21)
ExecutorService ioPool = Executors.newVirtualThreadPerTaskExecutor(); // Java 21
```

**Never use `newCachedThreadPool` for SQS consumers** — a burst of 10K messages would spawn 10K threads simultaneously, causing OOM before the pool self-regulates.

**Never use unbounded queues with `newFixedThreadPool` in production** without a `RejectedExecutionHandler` — the default `LinkedBlockingQueue` has no cap, tasks pile up in memory under load with no backpressure signal.

```java
// Production-grade: bounded queue + caller-runs backpressure
new ThreadPoolExecutor(
    coreSize, maxSize,
    60L, TimeUnit.SECONDS,
    new ArrayBlockingQueue<>(500),       // bounded
    new ThreadPoolExecutor.CallerRunsPolicy() // backpressure: caller thread executes on overflow
);
```

---

### Virtual threads (Java 21) — how they work and pitfalls

**How they work:**

Platform threads (OS threads) are expensive — ~1MB stack, ~1ms context switch. You can run ~thousands per JVM.

Virtual threads are JVM-managed, cheap (~few KB). The JVM scheduler mounts them onto a small pool of carrier (OS) threads. When a virtual thread blocks on I/O, it **unmounts** from the carrier thread — the carrier thread picks up another virtual thread. No OS thread sits idle waiting.

```java
// Java 21 — create 100K concurrent virtual threads with no OOM
try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
    IntStream.range(0, 100_000).forEach(i ->
        executor.submit(() -> callExternalCurrencyApi(i))
    );
}
```

**In this task processor:** Each SQS message triggers a blocking DynamoDB write + external API call. With platform threads, 200 concurrent messages = 200 blocked OS threads. With virtual threads, the carrier pool (typically `availableProcessors()` size) handles all 200 by unmounting during I/O.

**Pitfalls:**

1. **Thread pinning** — a virtual thread gets pinned (cannot unmount) during `synchronized` blocks or native calls. A pinned virtual thread occupies a carrier thread, defeating the purpose.
```java
// BAD — pins the carrier thread during I/O inside synchronized
synchronized (lock) {
    callExternalApi(); // I/O here, virtual thread cannot unmount
}

// GOOD — use ReentrantLock instead, supports unmounting
ReentrantLock lock = new ReentrantLock();
lock.lock();
try { callExternalApi(); }
finally { lock.unlock(); }
```

2. **ThreadLocal misuse** — virtual threads are created per task (millions). `ThreadLocal` values carried per thread multiply memory usage massively. Use `ScopedValue` (Java 21 preview) instead for request-scoped context.

3. **CPU-bound work** — virtual threads don't help. If the task processor runs `CALCULATE_INTEREST` with pure computation, virtual threads offer no benefit over a fixed platform thread pool sized to CPU cores.

4. **Thread pool metrics** — traditional pool metrics (active count, queue size) don't apply to virtual threads. You need task-level instrumentation instead.

---

### synchronized vs ReentrantLock vs StampedLock

| | `synchronized` | `ReentrantLock` | `StampedLock` |
|---|---|---|---|
| Syntax | keyword | explicit lock/unlock | stamp-based API |
| Interruptible wait | No | Yes (`lockInterruptibly`) | Yes |
| Try-lock with timeout | No | Yes (`tryLock(timeout)`) | Yes |
| Fairness option | No | Yes (fair constructor) | No |
| Condition variables | One per object | Multiple per lock | No |
| Read/write separation | No | No (use ReadWriteLock) | Yes (optimistic read) |
| Virtual thread pinning | **Yes — pins carrier** | No | No |
| Complexity | Low | Medium | High |

**When to use each:**

**`synchronized`** — simple mutual exclusion, no timeout needed, no virtual threads involved:
```java
synchronized (this) {
    counter++;
}
```

**`ReentrantLock`** — need timeout, interruptibility, or multiple condition variables. Also required when using virtual threads (avoids pinning):
```java
if (lock.tryLock(100, TimeUnit.MILLISECONDS)) {
    try { processTask(); }
    finally { lock.unlock(); }
} else {
    // timed out — handle contention
}
```

**`StampedLock`** — high-read, low-write scenarios where you want optimistic reads without blocking:
```java
StampedLock sl = new StampedLock();

// Optimistic read — no lock acquired
long stamp = sl.tryOptimisticRead();
double result = compute();
if (!sl.validate(stamp)) {
    // someone wrote — fall back to full read lock
    stamp = sl.readLock();
    try { result = compute(); }
    finally { sl.unlockRead(stamp); }
}
```

In this task processor: the `ConcurrentHashMap<taskId, SseEmitter>` doesn't need explicit locks — `ConcurrentHashMap` handles its own. For custom shared state (e.g., a rate-limiter counter), use `ReentrantLock` with virtual threads.

---

### How does a deadlock happen and how do you prevent it?

**Deadlock requires all four Coffman conditions simultaneously:**
1. **Mutual exclusion** — a resource can only be held by one thread
2. **Hold and wait** — thread holds one lock while waiting for another
3. **No preemption** — locks can't be forcibly taken
4. **Circular wait** — Thread A waits for Thread B's lock; Thread B waits for Thread A's lock

**Example in a task processor context:**
```java
// Thread A — processing a CONVERT_CURRENCY task
synchronized (currencyServiceLock) {
    synchronized (dynamoDbLock) { // waits for dynamoDbLock
        updateTask();
    }
}

// Thread B — processing a CALCULATE_INTEREST task
synchronized (dynamoDbLock) {
    synchronized (currencyServiceLock) { // waits for currencyServiceLock
        updateTask();
    }
}
// Thread A holds currencyServiceLock, waits for dynamoDbLock
// Thread B holds dynamoDbLock, waits for currencyServiceLock → DEADLOCK
```

**Prevention strategies:**

1. **Lock ordering** — always acquire locks in the same global order:
```java
// Both threads always acquire currencyServiceLock before dynamoDbLock
synchronized (currencyServiceLock) {
    synchronized (dynamoDbLock) { ... }
}
```

2. **Try-lock with timeout** — if you can't acquire in time, back off and retry:
```java
if (lock1.tryLock(50, TimeUnit.MS) && lock2.tryLock(50, TimeUnit.MS)) {
    try { ... }
    finally { lock1.unlock(); lock2.unlock(); }
} else {
    // back off
}
```

3. **Lock-free data structures** — `ConcurrentHashMap`, `AtomicReference`, etc. eliminate the need for explicit locks entirely.

4. **Single lock granularity** — if two resources are always updated together, protect them with one lock instead of two.

**Detection:** `jstack <pid>` shows deadlocked threads in thread dumps. In production, use JMX: `ThreadMXBean.findDeadlockedThreads()`.

---

### ThreadLocal — use cases and dangers

`ThreadLocal` stores a per-thread variable — each thread sees its own isolated copy without synchronization.

**Legitimate use cases:**
```java
// 1. Per-thread SimpleDateFormat (not thread-safe, expensive to create)
ThreadLocal<SimpleDateFormat> dateFormat =
    ThreadLocal.withInitial(() -> new SimpleDateFormat("yyyy-MM-dd"));

// 2. Request-scoped context in a servlet/filter chain
ThreadLocal<String> requestId = new ThreadLocal<>();
// In filter: requestId.set(UUID.randomUUID().toString())
// In service: requestId.get() — no need to pass it through every method
// In filter cleanup: requestId.remove() ← CRITICAL
```

**In this task processor:** If the task-manager uses a servlet thread per request (platform threads), a `ThreadLocal<String>` holding the `requestId` for log correlation is valid and common.

**Dangers:**

1. **Memory leaks in thread pools** — thread pool threads are never destroyed. If you `set()` but forget `remove()`, the value lives for the JVM's lifetime:
```java
// BUG — TaskEntity held in memory forever via thread pool thread
threadLocal.set(largeTaskEntity);
processTask();
// forgot threadLocal.remove() — object never GC'd
```

2. **Virtual thread incompatibility** — virtual threads are created per task (potentially millions). `ThreadLocal` per virtual thread = one copy per task = potential OOM:
```java
// With 100K virtual threads, this allocates 100K DateFormat instances
ThreadLocal<SimpleDateFormat> fmt = ThreadLocal.withInitial(SimpleDateFormat::new);
```
Use `ScopedValue` (Java 21) instead — immutable, automatically cleaned up when the scope exits.

3. **Context not propagated to child threads** — if you spawn a child thread from a request thread, the child sees no `ThreadLocal` values. Use `InheritableThreadLocal` (but this copies on thread creation, not per-access) or pass context explicitly.

**Rule:** Always call `threadLocal.remove()` in a `finally` block when using thread pools.

---

### CompletableFuture — async task chaining

`CompletableFuture` is Java's primary tool for non-blocking async pipelines. It represents a value that will be available in the future and lets you chain transformations without blocking.

**Core operations:**

```java
// Submit task — runs on ForkJoinPool.commonPool() by default
CompletableFuture<TaskResult> future = CompletableFuture.supplyAsync(() -> processTask(taskId));

// Transform result — still async
CompletableFuture<String> resultJson = future
    .thenApply(result -> objectMapper.writeValueAsString(result));

// Side effect (no return value)
future.thenAccept(result -> saveToDynamoDb(result));

// Chain another async step
future.thenCompose(result -> CompletableFuture.supplyAsync(() -> notifyClient(result)));

// Handle errors
future.exceptionally(ex -> TaskResult.failed(ex.getMessage()));

// Combine two futures
CompletableFuture.allOf(future1, future2).thenRun(() -> System.out.println("both done"));
```

**In this task processor — async SQS + DynamoDB pipeline:**

```java
public CompletableFuture<Void> processMessage(TaskMessage msg) {
    return CompletableFuture
        .supplyAsync(() -> claimTask(msg.getTaskId()), workerPool)   // conditional DynamoDB write
        .thenComposeAsync(claimed -> {
            if (!claimed) return CompletableFuture.completedFuture(null); // already taken
            return CompletableFuture.supplyAsync(() -> executeTask(msg), workerPool);
        })
        .thenAcceptAsync(result -> {
            updateDynamo(msg.getTaskId(), result);
            sendResultMessage(result);
        }, ioPool)
        .exceptionally(ex -> {
            markFailed(msg.getTaskId(), ex.getMessage());
            return null;
        });
}
```

**Key pitfalls:**

1. **Default pool is ForkJoinPool.commonPool()** — shared across the JVM. Long-blocking tasks starve other futures. Always pass an explicit `Executor`:
```java
CompletableFuture.supplyAsync(() -> blockingCall(), dedicatedPool);
```

2. **Exception handling** — exceptions swallowed silently if you don't attach `exceptionally` or `handle`. A future that throws and is never awaited disappears with no log.

3. **`join()` vs `get()`** — `get()` throws checked `ExecutionException`, `join()` throws unchecked `CompletionException`. Prefer `join()` in lambda chains; use `get(timeout)` at the top level to avoid infinite blocking.

---

### CountDownLatch vs CyclicBarrier vs Semaphore

These three synchronizers solve different coordination problems:

**CountDownLatch — wait for N events to complete (one-shot)**
```java
// Task processor: wait for all 3 subtasks to finish before sending result
CountDownLatch latch = new CountDownLatch(3);

executor.submit(() -> { convertCurrency(); latch.countDown(); });
executor.submit(() -> { validatePayload(); latch.countDown(); });
executor.submit(() -> { fetchExchangeRate(); latch.countDown(); });

latch.await(); // blocks until count reaches 0
sendResult();
```
- Count only goes down, never resets — **one-shot use only**
- One thread waits, many threads count down

**CyclicBarrier — all threads wait for each other at a checkpoint (reusable)**
```java
// All worker threads must finish Phase 1 before any starts Phase 2
CyclicBarrier barrier = new CyclicBarrier(3, () -> System.out.println("phase complete"));

// Each worker thread calls:
doPhase1Work();
barrier.await(); // all 3 must reach here before any continues
doPhase2Work();
```
- All N threads block until all N arrive — then all released together
- Reusable (cyclic) — after release, barrier resets for the next round
- Use for parallel batch processing where phases must synchronize

**Semaphore — limit concurrent access to a resource**
```java
// Limit concurrent external API calls to 10 (rate limiting)
Semaphore rateLimiter = new Semaphore(10);

public TaskResult callCurrencyApi(String pair) {
    rateLimiter.acquire();       // blocks if 10 calls already in flight
    try {
        return externalApi.convert(pair);
    } finally {
        rateLimiter.release();   // always release
    }
}
```
- Controls how many threads can access a resource simultaneously
- `acquire()` blocks when count is 0; `release()` increments count
- Use for connection pool limits, rate limiting, throttling

**Summary:**

| | CountDownLatch | CyclicBarrier | Semaphore |
|---|---|---|---|
| Pattern | Wait for N completions | Rendezvous N threads | Limit N concurrent accesses |
| Reusable | No | Yes | Yes |
| Who waits | One (or more) waiters | All N participants | Any thread exceeding permit count |
| Task processor use | Wait for parallel subtask init | Batch phase synchronization | Rate-limit external API calls |

---

### What is thread starvation and livelock?

**Thread starvation** — a thread is perpetually denied CPU time because higher-priority threads or an unfair scheduler always preempt it.

**Example in this task processor:**
```java
// Fixed thread pool with 4 threads
// 3 long-running CALCULATE_INTEREST tasks monopolize the pool
// CONVERT_CURRENCY tasks queue indefinitely — starved
ExecutorService pool = Executors.newFixedThreadPool(4);
```

**Causes:**
- Unfair lock acquisition — `synchronized` has no fairness guarantee; the same thread can re-acquire repeatedly
- Priority inversion — low-priority thread holds a lock that a high-priority thread needs
- Unbounded task queues — important tasks wait behind a flood of lower-priority tasks

**Fixes:**
- `new ReentrantLock(true)` — fair lock, FIFO acquisition order
- Separate thread pools per task type — `CALCULATE_INTEREST` pool cannot starve `CONVERT_CURRENCY` pool
- Priority queues — `PriorityBlockingQueue` orders tasks by priority before execution

---

**Livelock** — threads are not blocked but constantly react to each other, making no progress. CPU is 100%, work is 0%.

**Classic example:**
```java
// Two workers both detect a conflict and both back off and retry simultaneously
// They keep colliding at the same moment forever
while (true) {
    if (tryClaimTask(taskId)) break;
    Thread.sleep(100); // both sleep the same amount → both retry at the same time → both fail again
}
```

**Fix — randomised backoff:**
```java
Random rand = new Random();
while (true) {
    if (tryClaimTask(taskId)) break;
    Thread.sleep(50 + rand.nextInt(100)); // random delay breaks synchronisation
}
```

This is exactly how DynamoDB conditional write retries should be implemented — exponential backoff with jitter, not fixed-interval polling.

**Livelock vs Deadlock:**
- Deadlock: threads are **blocked**, waiting indefinitely
- Livelock: threads are **running**, but doing useless work in a loop
- Both result in zero progress; livelock is harder to detect (CPU looks busy)

---

## API / Endpoint Design

### Why did you choose this endpoint structure?

The REST structure follows resource-oriented design:

```
POST   /tasks          → submit a new task (create)
GET    /tasks/{taskId} → poll task status (read)
```

**Design decisions:**

- **Noun-based URLs** (`/tasks` not `/submitTask`) — URLs identify resources, verbs come from HTTP methods
- **Async by design** — `POST /tasks` returns `202 Accepted` with a `taskId`, not `200 OK` with a result. The result isn't ready yet; forcing synchronous response would block the connection for the entire processing duration
- **Polling over callbacks** — simpler for clients who don't have a public webhook endpoint. Trade-off: polling generates load; SSE or webhooks are better at scale
- **`taskId` in the path, not query string** — `/tasks/{taskId}` is a direct resource reference, cacheable at the CDN/proxy level

**What's missing:** a `GET /tasks` list endpoint with filtering (by status, type, date range). Omitted from MVP but the DynamoDB GSI design enables it later.

---

### How would you version this REST API?

**Option 1 — URL path versioning (recommended):**
```
/v1/tasks
/v2/tasks
```
Simple, explicit, easy to route at the load balancer. Cache-friendly. Most common in practice.

**Option 2 — Header versioning:**
```
Accept: application/vnd.taskprocessor.v2+json
```
Cleaner URLs, but harder to test in a browser and easy to forget in clients.

**Option 3 — Query param versioning:**
```
/tasks?version=2
```
Least preferred — pollutes the URL, breaks caching.

**Concrete strategy for this system:**

1. Start at `/v1/tasks`
2. When a new task type requires a different response shape, introduce `/v2/tasks`
3. Run v1 and v2 in parallel for a deprecation window (typically 6 months)
4. v1 and v2 share the same worker — `TaskMessage` includes an `apiVersion` field the worker uses to format the response

**Never version internal SQS messages** the same way as the API — message schema evolution uses the additive field strategy, not URL versioning.

---

### How do you handle error responses and validation?

**Validation layers:**

```
Client → [API validation] → Manager → [Schema validation] → SQS → Worker → [Domain validation]
```

**Layer 1 — API validation (400 Bad Request):**
```java
public class TaskSubmitRequest {
    @NotNull
    private TaskType type;

    @NotNull
    private JsonNode payload;
}
```
```json
{
  "status": 400,
  "error": "VALIDATION_ERROR",
  "violations": [
    { "field": "type", "message": "must not be null" }
  ]
}
```

**Layer 2 — Task-type-specific payload validation (422 Unprocessable Entity):**
```json
{
  "status": 422,
  "error": "INVALID_PAYLOAD",
  "message": "amount must be positive, got: -100"
}
```

**Layer 3 — Domain errors from worker (captured in TaskEntity):**
```json
{
  "taskId": "abc-123",
  "status": "FAILED",
  "error": {
    "code": "UNSUPPORTED_CURRENCY_PAIR",
    "message": "EUR/JPY not supported",
    "category": "PERMANENT"
  }
}
```

**Standard error envelope (all errors):**
```json
{
  "status": 400,
  "error": "ERROR_CODE",
  "message": "human readable",
  "requestId": "x-request-id-header-value",
  "timestamp": "2024-01-15T10:30:00Z"
}
```
`requestId` is critical for correlating API errors with logs.

---

## Database

### Database indexing — how and when to use it?

An index is a separate data structure (typically a B-tree or hash) that maintains a sorted copy of one or more columns, allowing the DB to find rows without a full scan.

**When to add an index:**
- Columns in `WHERE`, `JOIN ON`, `ORDER BY`, `GROUP BY` clauses that appear in slow queries
- Foreign keys — without an index, a delete on the parent table causes a full scan on the child table
- Columns with high cardinality (many unique values)

**When NOT to add an index:**
- Tables with heavy write workloads — every `INSERT`/`UPDATE`/`DELETE` must update all indexes. A table with 10 indexes pays 10x the write cost
- Small tables that fit in memory — full scan is faster than index lookup + row fetch
- Columns rarely used in queries

**In this task processor (DynamoDB context):**

```
Primary: taskId (partition key)         ← O(1) lookup by taskId — polling use case
GSI-1:   createdDate / createdAt        ← range queries: "tasks from last 24h"
GSI-2:   status / createdAt             ← operational queries: "all FAILED tasks today"
```

GSIs cost extra WCUs on every write — only add them for query patterns you actually have.

---

### Optimistic vs. pessimistic locking at the DB level

**Pessimistic locking (DB-level):**
```sql
-- PostgreSQL: lock the row for the duration of your transaction
SELECT * FROM tasks WHERE task_id = 'abc' FOR UPDATE;
-- Other sessions block here until your transaction commits
UPDATE tasks SET status = 'PROCESSING' WHERE task_id = 'abc';
COMMIT;
```
The row is physically locked. No other transaction can read (with `FOR UPDATE`) or modify it. Guaranteed no conflict, but throughput suffers under contention.

**Optimistic locking (version column):**
```sql
-- Add a version column
ALTER TABLE tasks ADD COLUMN version INT DEFAULT 0;

-- Read
SELECT *, version FROM tasks WHERE task_id = 'abc';  -- version = 5

-- Write — only succeeds if no one else updated since your read
UPDATE tasks SET status = 'PROCESSING', version = 6
WHERE task_id = 'abc' AND version = 5;
-- 0 rows updated = conflict → retry
```

**DynamoDB equivalent (used in this system):**
```java
conditionExpression("version = :expectedVersion")
// + updateExpression("SET version = version + 1")
```

**Choose pessimistic when:** you cannot afford to retry, or contention is genuinely high (many writers on the same row).

**Choose optimistic when:** reads vastly outnumber conflicts, retry is cheap, and you want read scalability.

---

### SQL query optimization

**Step 1 — EXPLAIN / EXPLAIN ANALYZE first:**
```sql
EXPLAIN ANALYZE SELECT * FROM tasks WHERE status = 'PENDING' AND created_at > NOW() - INTERVAL '1 day';
```
Look for: `Seq Scan` (bad at scale) vs `Index Scan` (good). Check `actual rows` vs `estimated rows` — large divergence means stale statistics.

**Step 2 — Index the right columns:**
```sql
CREATE INDEX idx_tasks_status_created ON tasks(status, created_at DESC);
-- Composite index covers both WHERE status = ? AND ORDER BY created_at
```

**Step 3 — Avoid SELECT *:**
```sql
-- Bad: fetches payload + result columns (potentially large)
SELECT * FROM tasks WHERE status = 'PENDING';

-- Good: only fetch what the query needs
SELECT task_id, status, created_at FROM tasks WHERE status = 'PENDING';
```

**Step 4 — Avoid N+1 queries:**
```sql
-- Bad: 1 query for tasks + N queries for results
-- Good: JOIN or batch fetch
SELECT t.*, r.result FROM tasks t
LEFT JOIN task_results r ON t.task_id = r.task_id
WHERE t.status = 'COMPLETED';
```

**Step 5 — Pagination over OFFSET:**
```sql
-- Bad: OFFSET 10000 still reads 10000 rows to discard them
SELECT * FROM tasks ORDER BY created_at LIMIT 20 OFFSET 10000;

-- Good: keyset pagination
SELECT * FROM tasks WHERE created_at < :lastSeenCreatedAt ORDER BY created_at DESC LIMIT 20;
```

---

## System Design

### How would you scale this task processor?

**Current architecture bottlenecks at scale:**

```
Client → [task-manager: 1 instance] → DynamoDB → SQS → [task-worker: 1 instance]
```

**Scaling each layer:**

**1. task-manager (stateless REST API)**
- Deploy behind an ALB with auto-scaling group
- Each instance is identical — no session state, `taskId` is the only reference
- Java 21 virtual threads handle thousands of concurrent connections per instance without thread pool exhaustion

**2. SQS (already elastic)**
- SQS Standard queues have no throughput limit
- If ordering matters, FIFO queues cap at 3,000 msg/s per message group

**3. DynamoDB**
- Switch to on-demand capacity mode — scales instantly with no pre-provisioning
- Ensure `taskId` is UUID v4 (random) to distribute writes across partitions
- Add DAX (DynamoDB Accelerator) as an in-memory cache for read-heavy polling patterns

**4. task-worker (the true scaling lever)**
- Workers are stateless — scale horizontally
- Tie auto-scaling to SQS metric: `ApproximateNumberOfMessagesVisible`
- For CPU-bound tasks (interest calculation): scale conservatively
- For I/O-bound tasks (currency API calls): scale aggressively

**5. Results processing**
- Increase `results-queue` consumer concurrency:
```java
@Bean
public SimpleMessageListenerContainerFactory factory() {
    factory.setConcurrency(10); // 10 concurrent result consumers
}
```

---

### How would you handle high-throughput task submission at scale?

**The submission pipeline at 10K tasks/s:**

```
10K tasks/s
    ↓
[API Gateway / ALB]        ← rate limiting, DDoS protection
    ↓
[task-manager fleet]       ← stateless, horizontally scaled
    ↓
[DynamoDB on-demand]       ← write bottleneck — must handle 10K WCU/s+
    ↓
[SQS tasks-queue]          ← no bottleneck, absorbs bursts
    ↓
[worker fleet]             ← scales with queue depth
```

**Problem 1 — DynamoDB write spikes:**
- **Write buffering** — batch incoming tasks in memory for 50ms, use `batchWriteItem` (25 items per call). Reduces 10K individual writes to 400 batch calls.
- Trade-off: 50ms additional latency on the submission path vs. 25x reduction in DynamoDB API calls.

**Problem 2 — SQS send latency under burst:**
- **Async SQS send** — respond `202 Accepted` to the client immediately after DynamoDB write succeeds. Send to SQS asynchronously. Use the outbox pattern as the safety net if the async send fails.

**Problem 3 — Worker throughput not matching submission rate:**
```
scale out: ApproximateNumberOfMessagesVisible > 1000 for 60s → add 5 workers
scale in:  ApproximateNumberOfMessagesVisible < 100 for 300s → remove workers
```
- **Task prioritization** — separate queues per priority level. High-priority tasks go to `tasks-priority-queue` with more workers allocated.

**Problem 4 — Thundering herd on task completion:**
- Cache task status in Redis with a short TTL (5s)
- Worker invalidates cache on status change
- Polling clients read from Redis, not DynamoDB directly

**Summary architecture at 10K TPS:**

```
Client
  → ALB (rate limiting)
  → task-manager fleet (auto-scaled, virtual threads)
  → [async] DynamoDB batch write (on-demand) + Outbox record
  → [outbox poller] → SQS tasks-queue
  → worker fleet (auto-scaled on queue depth)
  → DynamoDB update (conditional write)
  → SQS results-queue
  → results consumer (concurrent, 10+ threads)
  → Redis cache invalidation
  → SSE push to waiting clients
```

---

## System Design & Architecture

### Q1. Two SQS queues failure modes vs single-queue

**Failure modes introduced:**
- If `results-queue` is down, workers complete processing but can't report back — tasks stay in `PROCESSING` forever with no timeout to recover them
- Two queues = two sets of IAM permissions, DLQs, CloudWatch alarms to maintain
- Message ordering guarantees (if using FIFO) must be maintained on both queues independently

**If results-queue is down but tasks-queue is healthy:**

The naive design deadlocks — workers process tasks but results are lost. Fix:

1. **Worker-side retry with exponential backoff** on the results-queue send
2. **Local retry buffer** — worker writes result to a local retry table in DynamoDB if SQS send fails, a separate reconciliation job re-sends
3. **Outbox pattern** — worker writes result to DynamoDB atomically with task completion, a separate poller publishes to SQS. SQS becomes best-effort delivery, not the source of truth

The deeper point: the current design makes SQS the authority for result delivery. Moving authority to DynamoDB and making SQS a transport layer is more resilient.

---

### Q2. DynamoDB item size limit with large JsonNode payloads

DynamoDB hard limit is **400 KB per item**. `TaskEntity` stores `payload` + `result` both as `JsonNode` — for tasks like document processing or large datasets, you'll hit this.

**Mitigation strategies:**

1. **S3 offload pattern** — store payloads > threshold (e.g., 64KB) in S3, store only the S3 key in `TaskEntity`. Worker fetches from S3 using the key
2. **Compression** — gzip payload before storing as Binary attribute. Works for text-heavy payloads, transparent to callers
3. **Separate results table** — store large results in a `task-results` table keyed by `taskId`, keeping `TaskEntity` lean for status polling
4. **Enforce a max payload size at the API layer** — reject `POST /tasks` with 413 if payload exceeds limit. Simplest solution if domain allows it

Best practice: option 1 (S3 offload) with a size threshold check before write.

---

### Q3. Worker crashes after processing but before sending TaskResultMessage — exactly-once semantics

The current design has **at-least-once processing** with no exactly-once guarantee.

**Failure scenario:**
1. Worker receives SQS message, sets status to `PROCESSING` in DynamoDB
2. Worker completes calculation
3. Worker crashes before sending `TaskResultMessage` to results-queue
4. SQS visibility timeout expires → message becomes visible again
5. A second worker picks it up → task is processed twice

**What's missing:**
- No idempotency guard on the worker side
- No check like "if status is already `COMPLETED`, skip processing"
- `TaskStatus.PROCESSING` is not a terminal state — a second worker will proceed through it

**Fix:**
```java
// Before processing, attempt a conditional DynamoDB update:
// UPDATE task SET status = PROCESSING WHERE status = PENDING
// If this fails (condition not met), task was already picked up → skip
```

Use DynamoDB **conditional writes** (`ConditionExpression: "status = :pending"`) as a distributed lock. If two workers race, only one wins the conditional write. The loser gets a `ConditionalCheckFailedException` and discards the message.

---

## Distributed Systems & Reliability

### Q4. Polling redesign to WebSockets / SSE

**Current polling problem:** At intervals < 1s, you generate significant read load on DynamoDB. At intervals > 5s, user experience degrades. It also wastes resources — most polls return `PROCESSING` (no change).

**SSE redesign (simpler, recommended):**

```
GET /tasks/{taskId}/stream  → text/event-stream
```

task-manager holds the connection open. When the worker sends a `TaskResultMessage`, the results-queue consumer in task-manager pushes an SSE event to all connections waiting on that `taskId`.

**Changes needed across modules:**

| Module | Change |
|---|---|
| `shared` | No change — `TaskResultMessage` already has all needed fields |
| `task-manager` | Add SSE endpoint, maintain an in-memory `Map<taskId, SseEmitter>`, results-queue listener triggers emitter |
| `task-worker` | No change |

WebSockets are overkill here — the client never needs to send data after the initial request. SSE is unidirectional and simpler.

**Operational concern:** SSE connections are long-lived. With many concurrent tasks, connection pool exhaustion becomes a risk. Use a non-blocking server (Spring WebFlux / virtual threads in Java 21) instead of a thread-per-connection model.

---

### Q5. SQS visibility timeout and duplicate processing

**The race:**
1. Worker A picks up message, visibility timeout = 30s
2. Task takes 45s to process
3. At t=30s, message becomes visible again
4. Worker B picks it up and starts processing
5. Both workers eventually write `COMPLETED` to DynamoDB

**What the current state machine does wrong:**
`PROCESSING → COMPLETED` transition has no guard. Worker B will overwrite Worker A's result if they race on the DynamoDB write — last write wins.

**What's missing:**
1. **Visibility timeout extension** — worker should call `ChangeMessageVisibility` to heartbeat the SQS message while processing:
```java
// Every 20s while processing:
sqsClient.changeMessageVisibility(queue, receiptHandle, 30);
```
2. **Conditional DynamoDB write on completion** — only update to `COMPLETED` if current status is `PROCESSING` AND a worker-specific lock token matches. Prevents Worker B from overwriting Worker A's result.
3. **Idempotent result writes** — if a task is already `COMPLETED`, writing the same result again should be a no-op, not an error.

---

### Q6. DynamoDB write + SQS send — making it atomic (Outbox Pattern)

**The problem:**
```
1. DynamoDB.putItem(taskEntity)  ✓
2. SQS.sendMessage(taskMessage)  ✗  ← network blip
```
Task exists in DB as `PENDING` but worker never receives it. Task is stuck forever.

**Solutions ranked by complexity:**

**Option 1 — Retry at the API layer (naive):**
Retry SQS send on failure. Works for transient failures but not crash scenarios.

**Option 2 — Outbox Pattern (correct):**
1. Write `TaskEntity` to DynamoDB with status `PENDING`
2. Also write a record to a `task-outbox` DynamoDB table in the same transaction (DynamoDB supports transactions across up to 100 items)
3. A separate **outbox poller** reads `task-outbox`, sends to SQS, deletes the outbox record on success

```
[API] → DynamoDB transaction {TaskEntity + OutboxRecord}
[Poller] → reads OutboxRecord → SQS.send → delete OutboxRecord
```

Outbox poller is idempotent — if it crashes after send but before delete, it re-sends (SQS deduplication or worker idempotency handles the duplicate).

**Option 3 — DynamoDB Streams + Lambda:**
Enable DynamoDB Streams on the tasks table. A Lambda triggers on `INSERT` events and sends to SQS. Decouples the API from SQS entirely.

---

## Data Modeling & Schema Evolution

### Q7. Deployment ordering risk when adding TaskType.SEND_EMAIL

`TaskType` is an enum in the shared library — both services must recompile against the new version.

**Scenario A: Worker redeployed first, Manager still on old version**
- Manager never sends `SEND_EMAIL` tasks (doesn't know the enum constant)
- Worker has dead code for now — no impact. Safe.

**Scenario B: Manager redeployed first, Worker still on old version**
- Manager sends `TaskMessage` with `type: "SEND_EMAIL"` to SQS
- Worker tries to deserialize — Jackson calls `TaskType.valueOf("SEND_EMAIL")` → `IllegalArgumentException`
- Message fails, goes to DLQ
- Every `SEND_EMAIL` task submitted during the window is lost

**Correct deployment order:** Worker first, then Manager. Always deploy consumers before producers when adding new message types.

**Safer long-term fix:** Configure Jackson with `@JsonEnumDefaultValue` on an `UNKNOWN` constant:
```java
public enum TaskType {
    CONVERT_CURRENCY,
    CALCULATE_INTEREST,
    @JsonEnumDefaultValue UNKNOWN
}
```
Worker receives `UNKNOWN`, logs a warning, returns `FAILED` with a descriptive error. No crash, no DLQ pile-up.

---

### Q8. Schema evolution — adding required `priority` field without downtime

Never add a required field directly. This is the cardinal rule of distributed schema evolution.

**Step-by-step strategy:**

**Phase 1 — Add as optional with default (backward compatible):**
```java
// In TaskMessage
@JsonProperty("priority")
private Integer priority; // null = normal priority (default)
```
Deploy shared library. Both services compile. Worker treats `null` as normal priority.

**Phase 2 — Manager starts sending `priority`:**
Deploy manager that always sends `priority`. Old workers handle `null` (already deployed). New workers handle explicit value.

**Phase 3 — Worker enforces `priority`:**
Once all workers are on the new version, you can add validation. But never make it a hard deserialization failure.

**Key principle:** In distributed systems, fields are deprecated and removed over multiple release cycles — never in one. The shared library needs a versioning strategy:
- Semantic versioning: `1.x.x` for backward-compatible changes
- Never remove a field in a minor version

---

### Q9. Querying tasks by creation time — DynamoDB index design

DynamoDB cannot efficiently scan all items by a string timestamp — it would be a full table scan.

**Current schema problem:**
- Primary key: `taskId` (partition key only)
- No sort key, no GSI on `createdAt`

**Solution — Global Secondary Index (GSI):**

```
GSI: CreatedAtIndex
  Partition key: status (or a "bucket" like date string "2024-01-15")
  Sort key: createdAt (ISO 8601 sorts correctly as strings)
```

Query: *"all PENDING tasks from the last 24 hours"*
```
GSI partition key = "PENDING"
Sort key BETWEEN "2024-01-14T00:00:00Z" AND "2024-01-15T00:00:00Z"
```

**Problem with `status` as partition key:** Hot partitions — `PENDING` gets all writes during a spike.

**Better: date-bucketed partition key:**
```
GSI partition key: createdDate = "2024-01-15"  (derived field, YYYY-MM-DD)
Sort key: createdAt (full ISO 8601)
```

This distributes by day, supports time-range queries within a day, and avoids hot partition on `PENDING`.

---

## Operational & Scalability

### Q10. Preventing double-processing — DynamoDB conditional writes

The DynamoDB feature: **Conditional Expressions**.

```java
// Worker claims a task atomically:
UpdateItemRequest request = UpdateItemRequest.builder()
    .tableName("tasks")
    .key(Map.of("taskId", AttributeValue.fromS(taskId)))
    .updateExpression("SET #s = :processing")
    .conditionExpression("#s = :pending")  // ← only succeeds if still PENDING
    .expressionAttributeNames(Map.of("#s", "status"))
    .expressionAttributeValues(Map.of(
        ":processing", AttributeValue.fromS("PROCESSING"),
        ":pending", AttributeValue.fromS("PENDING")
    ))
    .build();
```

If two workers race:
- Worker A wins the conditional write → processes the task
- Worker B gets `ConditionalCheckFailedException` → discards the SQS message, moves on

Same pattern applies for `PROCESSING → COMPLETED` — only update if status is still `PROCESSING` to prevent a stale worker from overwriting a newer result.

This is **optimistic locking** — no distributed lock manager needed, DynamoDB's atomic operations handle it.

---

### Q11. On-call debugging — task completion rate drops from 98% to 60%

**Structured approach:**

**Step 1 — Isolate the layer (2 min)**
- Check SQS `tasks-queue` ApproximateNumberOfMessages — is it growing? (worker not consuming) or stable? (tasks not being submitted)
- Check `results-queue` depth — if growing, workers are completing but manager isn't consuming results
- Check DynamoDB CloudWatch: `SystemErrors`, `ThrottledRequests`, `ConsumedWriteCapacityUnits`

**Step 2 — Narrow to service (5 min)**
- Task-manager logs: are `POST /tasks` requests returning errors? 5xx rate?
- Task-worker logs: are messages being consumed? Processing exceptions? Timeout errors?
- SQS DLQ depth — are failed messages accumulating?

**Step 3 — Identify failure pattern**
- Are failures concentrated on one task type (`CONVERT_CURRENCY` only)?
- Are failures correlated with a specific worker instance (bad deployment)?
- Did the drop coincide with a deployment? Rollback candidate.

**Step 4 — Most likely root causes for 60% completion:**
1. **Worker OOM or crash loop** — partial fleet healthy, partial down
2. **DynamoDB throttling** — conditional writes failing, tasks stuck in PROCESSING
3. **SQS visibility timeout too short** — 40% of tasks reprocessed, causing DLQ buildup
4. **External dependency failure** — currency conversion API returning errors for a subset of currency pairs

**Metrics to instrument for next time:** task processing duration p99, per-task-type failure rate, SQS visibility timeout breach rate.

---

### Q12. Structured error model for TaskResultMessage

Current: `errorMessage: String` — useless at scale. You can't aggregate "connection refused to currency API" vs "NumberFormatException on malformed payload."

**Proposed error model:**

```java
@Data @Builder
public class TaskError {
    private String code;            // "EXTERNAL_API_UNAVAILABLE", "INVALID_PAYLOAD"
    private String message;         // human-readable detail
    private ErrorCategory category; // TRANSIENT, PERMANENT, VALIDATION
    private int attemptNumber;      // which retry this was
    private String component;       // "CurrencyConversionService"
}

public enum ErrorCategory {
    TRANSIENT,    // retry with backoff (network blip, timeout)
    PERMANENT,    // don't retry (invalid input, unsupported currency pair)
    VALIDATION    // client error, return 422 to caller
}
```

**How this enables the three requirements:**

**(a) Aggregate by root cause:**
`code` is a stable string. Query DynamoDB or push to CloudWatch metrics by `error.code`. Dashboards show "EXTERNAL_API_UNAVAILABLE: 847 failures in last hour."

**(b) Automated retry with backoff:**
Worker checks `category`:
```java
if (error.getCategory() == TRANSIENT && attemptNumber < MAX_RETRIES) {
    // return message to SQS with delay: 2^attemptNumber seconds
    sqsClient.changeMessageVisibility(handle, backoffSeconds(attemptNumber));
}
```

**(c) DLQ routing:**
After `MAX_RETRIES` on `TRANSIENT`, or immediately on `PERMANENT`, let the message exhaust its SQS receive count and flow to the DLQ automatically. A separate DLQ processor can alert, notify the submitter, or archive.

---

## Code & Design Quality

### Q13. @Data on TaskEntity — equals/hashCode danger

`@Data` generates `equals()` and `hashCode()` using **all fields**. For a mutable entity like `TaskEntity`, this is dangerous because:

**Bug scenario:**
```java
Set<TaskEntity> inProgress = new HashSet<>();
TaskEntity task = fetchFromDynamo(taskId);  // status = PROCESSING
inProgress.add(task);  // hashCode computed based on all fields including status

task.setStatus(TaskStatus.COMPLETED);  // mutate the object

inProgress.contains(task);  // returns FALSE — hashCode changed, bucket changed
inProgress.remove(task);    // FAILS — can never find it
```

The task is now **orphaned in the HashSet** — it can never be found or removed because its hash changed after insertion.

**Fix:**
```java
// Override equals/hashCode using only taskId
@EqualsAndHashCode(onlyExplicitlyIncluded = true)
public class TaskEntity {
    @EqualsAndHashCode.Include
    private String taskId;
    // other fields...
}
```

Identity (`taskId`) should be the basis of equality for entities, not value equality across all fields.

---

### Q14. Extensible task types with compile-time validation — without changing shared API

**Strategy: Handler pattern in the worker, with typed wrappers per task type:**

```java
// In shared library — stays stable
public class TaskMessage {
    private String taskId;
    private TaskType type;
    private JsonNode payload;  // unchanged
}

// In task-worker — type-safe payload classes per type
public class CurrencyConversionPayload {
    @NotNull private String fromCurrency;
    @NotNull private String toCurrency;
    @Positive private BigDecimal amount;
}

// Worker deserializes based on type
public interface TaskHandler<T, R> {
    TaskType getHandledType();
    T deserializePayload(JsonNode payload);  // throws if invalid
    R process(T payload);
}

@Component
public class CurrencyConversionHandler
    implements TaskHandler<CurrencyConversionPayload, CurrencyConversionResult> {

    @Override
    public TaskType getHandledType() { return TaskType.CONVERT_CURRENCY; }

    @Override
    public CurrencyConversionPayload deserializePayload(JsonNode payload) {
        CurrencyConversionPayload typed = objectMapper.treeToValue(payload, CurrencyConversionPayload.class);
        validator.validate(typed);  // throws ConstraintViolationException on bad payload
        return typed;
    }
}
```

Shared library API unchanged. New task type = new handler class with its own typed payload. Compile-time safety within the worker. `JsonNode` boundary is preserved for transport.

---

### Q15. Idempotency on POST /tasks — where to enforce it

**The three options and why placement matters:**

**Option A — API layer (request dedup key):**
Client sends `Idempotency-Key: <uuid>` header. Manager checks an `idempotency-keys` DynamoDB table. If key exists, return the existing task. If not, create task and store key.
- Pro: Client gets the same `taskId` back on retry
- Con: Requires client cooperation (sending the key)

**Option B — DynamoDB write (conditional put):**
Use `ConditionExpression: "attribute_not_exists(taskId)"` on the put.
- Pro: Prevents duplicate records
- Con: `taskId` is generated server-side (UUID) — a retry generates a new UUID, so this doesn't prevent logical duplicates

**Option C — SQS message deduplication (FIFO queues):**
SQS FIFO queues support a `MessageDeduplicationId`. Set it to `taskId`.
- Pro: Prevents duplicate processing
- Con: Only 5-minute dedup window; doesn't help for idempotent API calls

**Correct answer — combine A + B:**
1. Client sends `Idempotency-Key` header
2. Manager does a conditional DynamoDB write with `attribute_not_exists(idempotencyKey)`
3. On duplicate, return the original task response

**Why placement matters:** Option B alone doesn't prevent logical duplicates (different UUIDs, same intent). Option C alone doesn't prevent duplicate DB records. Only the API-layer idempotency key creates a true idempotent operation from the client's perspective.

---

## Bonus: Scaling to 10K TPS

### Q16. What breaks first at 10,000 task submissions/second

**Component-by-component analysis:**

| Component | Limit | At 10K TPS |
|---|---|---|
| REST API (Spring Boot) | ~1K–5K req/s per instance | Horizontally scalable behind ALB. Not the bottleneck. |
| SQS Standard Queue | Effectively unlimited | Not a bottleneck. |
| DynamoDB writes | Depends on provisioned WCUs | **Breaks first** |
| Worker fleet | Scales with queue depth | Horizontally scalable. Not the bottleneck. |

**DynamoDB is the bottleneck:**

At 10K TPS, each `POST /tasks` does at minimum:
1. `putItem` on `tasks` table (1 WCU)
2. `putItem` on `idempotency-keys` table (1 WCU)
3. Result updates on completion (~10K more WCUs)

That's ~30,000 WCUs/second sustained.

**Hot partition risk:** Sequential or time-based UUIDs cluster writes on the same DynamoDB partition. Use random UUIDs (v4) to distribute writes.

**Scaling strategy:**

1. **DynamoDB on-demand mode** — no capacity planning, scales instantly
2. **Write sharding on GSIs** — add shard suffix to GSI partition key (`PENDING_1`, `PENDING_2`) to avoid hot partitions on status-based indexes
3. **Batch writes** — `batchWriteItem` handles up to 25 items per call, reducing round trips for bulk submissions
4. **Read caching** — `GET /tasks/{taskId}` polling at scale generates massive read load. Put Redis (ElastiCache) in front of DynamoDB for status reads; worker invalidates on status change
5. **Worker auto-scaling** — tie ECS/EC2 auto-scaling to SQS `ApproximateNumberOfMessages` metric so worker fleet grows with queue depth

**Summary:** DynamoDB write capacity is the first component requiring explicit design attention. Everything else scales horizontally with standard configuration.
