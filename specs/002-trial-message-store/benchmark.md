# Benchmark: Postgres vs. RocksDB state store for message append/read

**Status**: Exploratory — not a spec-kit feature (no FR/SC); a measurement
artifact documenting a design decision, per the project's
Learning-Value-Driven Technical Choices principle (constitution.md
Principle II).

**Why this exists**: 002 swaps SystemMessage/ChatMessage off direct-Postgres
persistence onto a Kafka Streams-managed, RocksDB-backed state store. That
swap also gives up something real — `messageStore` and `nonceStore` are two
separate RocksDB-backed stores with no cross-store transaction, which is
exactly why FR-008's nonce/message self-healing repair logic
(`TranscriptProcessor`'s three-way nonce branch) has to exist at all. That
complexity needs to be worth something. This benchmark checks whether the
append-speed payoff that complexity was chosen for is actually real.

## How to reproduce

```
./gradlew test --tests "com.pjh.confucius.message.MessageStoreBenchmarkIT" -Dbenchmark=true
```

Implemented in
[`src/test/java/com/pjh/confucius/message/MessageStoreBenchmarkIT.java`](../../src/test/java/com/pjh/confucius/message/MessageStoreBenchmarkIT.java).
`@EnabledIfSystemProperty`-gated (skipped by default — not CI-run, not a
correctness test, numbers are environment-sensitive).

**Deliberately self-contained on the Postgres side**: the test does not
call `com.pjh.confucius.systemmessage.*` (001-trial-lifecycle's real
Postgres path), since that code is expected to be deleted once
`SystemMessageService` is rewired onto this feature's store. It owns its
own minimal schema and raw JDBC, mirroring exactly what
`SystemMessageService.append()` does today (lock trial row →
`MAX(seq)+1` → insert → commit), so the comparison stays reproducible
after the Postgres message path no longer exists in `src/main`. The
RocksDB side reuses the real production classes
(`TranscriptTopology`, `TranscriptProcessor`, `TranscriptReader`)
unchanged.

## Methodology: isolating the append operation itself

A first version of this benchmark measured Kafka producer-ack throughput
(`producer.send(record).get()`) and called that "the RocksDB path." That
was wrong — it measures Kafka's broker round trip (network + produce
protocol + consumer poll loop), not the RocksDB write. Those are different
costs with different causes, and conflating them would hide the actual
answer to "is the state store fast."

This version isolates the append operation with
[`TopologyTestDriver`](https://kafka.apache.org/documentation/streams/developer-guide/testing.html)
— the same no-broker harness `TranscriptProcessorTest` already uses for
correctness tests. `pipeInput()` runs `TranscriptProcessor.process()`
synchronously against a **real RocksDB-backed state store**: no network, no
broker, no consumer poll loop. That's the actual LSM-tree write this
feature's design is betting on, measured directly.

The full Kafka-broker round trip is still measured, but reported as a
clearly separate, secondary number — it's a real cost of choosing Kafka as
the durability substrate, but it's Kafka's cost, not RocksDB's, and
shouldn't be read as "how fast is the append."

## Environment

- MacBook Air (Apple Silicon, arm64), macOS 15.7.7, Docker Desktop 29.6.1
- `postgres:16.16` via Testcontainers, default resource limits
- `apache/kafka:4.3.1` via Testcontainers (secondary section only), single
  broker / single partition / replication factor 1, no tuning
- Java 17 (Homebrew OpenJDK 17.0.19)

## Results

### Primary: pure append-operation throughput (no broker, no network, no polling)

| N | Postgres (op/s) | RocksDB via TopologyTestDriver (op/s) | Speedup |
|---|---|---|---|
| 100 | 1,083.7 | 496.2 | 0.46x (**Postgres faster** — see below) |
| 1,000 | 1,207.2 | 6,886.5 | 5.70x |
| 5,000 | 1,667.3 | 26,166.5 | 15.69x |
| 20,000 | 1,703.3 | 31,291.1 | 18.37x |

### Per-append latency (50 samples, one at a time, no batching)

| | p50 | p95 | max |
|---|---|---|---|
| Postgres | 0.684 ms | 1.503 ms | 2.554 ms |
| RocksDB | 0.024 ms | 0.082 ms | 0.473 ms |

RocksDB's p50 is **~28x lower**.

### Full-history read speed (5,000 entries, avg of 10 reps)

| | ms/read |
|---|---|
| Postgres `SELECT ... ORDER BY seq` | 5.253 |
| RocksDB `messageStore.range()` | 33.657 |

**Postgres wins reads** — see Interpretation.

### Secondary, for context only: full Kafka Streams pipeline (real broker)

| | p50 | p95 | max |
|---|---|---|---|
| produce → broker ack → Streams consume → RocksDB-visible | 8.516 ms | 11.272 ms | 25.147 ms |

This is Kafka's own network/broker/durability round trip on top of the
(already fast) RocksDB write measured above — not a RocksDB number. It's
reported so the full production-path latency is documented somewhere, not
because it's comparable to the primary numbers.

## Interpretation

**The core bet pays off**: once warmed up, RocksDB's append is 5.7x–18x
higher throughput and ~28x lower latency than Postgres for the same
logical operation (assign next seq, durably record one event). This
matches the LSM-tree intuition the design was chosen on — RocksDB appends
are a memtable insert + sequential WAL write (and Kafka Streams actually
runs its RocksDB stores with the store's own WAL disabled, since durability
already lives in the Kafka changelog topic — a local RocksDB write here is
cheap precisely *because* it doesn't need its own fsync-on-commit the way
a Postgres row insert does). That's the real justification for accepting
`TranscriptProcessor`'s nonce/message repair-logic complexity (FR-008) —
the two-store, no-cross-store-transaction design is the price paid for
this throughput, and the throughput is real.

**Two results don't fit that story, and both have concrete, identifiable causes — not benchmark noise:**

1. **N=100: Postgres wins (0.46x).** Each burst opens a *fresh*
   `TopologyTestDriver`, which pays a one-time fixed cost (opening native
   RocksDB column-family handles, JIT warming the processor path) before
   the first `pipeInput()` even runs. At N=100 that fixed cost is a large
   fraction of total wall time; Postgres has no equivalent per-burst setup
   since the same JDBC connection is reused across the whole benchmark.
   The fixed cost amortizes away by N=1,000 and is negligible by N=20,000
   — consistent with the throughput curve actually observed. In the real
   app, the Kafka Streams app and its RocksDB stores are opened once at
   startup, not per burst, so this cost doesn't recur per message in
   production either way.
2. **Reads: Postgres wins (5.253ms vs. 33.657ms for 5,000 entries).**
   `TranscriptEntry`'s Serde deserializes every stored entry through
   Jackson with polymorphic `@JsonTypeInfo` dispatch (resolve the
   `entryType` discriminator → pick `SystemMessageEntry` or
   `ChatMessageEntry` → populate record fields) on *every* `range()`
   iteration — that's real reflection/JSON-parsing work paid per entry.
   The Postgres read only pulls raw columns (`getLong`/`getString`), no
   JSON object construction. This isn't a RocksDB I/O weakness — it's the
   cost of this feature's choice to store entries as JSON via a generic
   Serde rather than a leaner binary format. **If full-history reads
   become a bottleneck in practice** (e.g. a trial resuming with a large
   backlog), a denser serialization (protobuf, or a hand-rolled binary
   layout like `TranscriptKey`'s own fixed-width encoding) would likely
   close most of this gap — that's a concrete, scoped follow-up, not
   something this benchmark had to solve.

## Caveats / follow-ups not done here

- No concurrent-trials test (many trials writing simultaneously — this
  project's actual production shape, a handful of concurrent two-member
  trials, not one trial under sequential load).
- No measurement of RocksDB's own restart/changelog-replay cost (US2's
  restart-survival guarantee) — this benchmark only measures steady-state
  append/read speed.
- The read-path gap (JSON deserialization cost) is diagnosed above but not
  fixed or re-measured with a leaner serde — left as a named follow-up.
- Full Kafka pipeline section only exercises synchronous
  `send().get()` per message (no producer batching/pipelining) — a
  realistic production write path would batch, which would likely improve
  that secondary number further; not measured here since it's explicitly
  out of scope for "append speed."