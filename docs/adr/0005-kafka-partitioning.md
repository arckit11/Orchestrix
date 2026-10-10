# ADR 0005: Kafka Topic Partitioning Strategy and Message Key Design

## Status
Accepted

## Context
In Orchestrix Phase 3, job lifecycle events are published to the primary Kafka event topic `orchestrix.jobs`.
Because Kafka enforces message ordering **strictly at the partition level** (not globally across the entire topic), the choice of message key and partition topology fundamentally determines:
1. Ordering guarantees for dependent state transitions.
2. Parallel throughput and worker scalability.
3. Partition hot-spotting vs. uniform load distribution.

---

## Decision

### 1. Partition Key: `jobId`
We define `jobId.toString()` (the UUID of the job aggregate root) as the Kafka record key for all events published to `orchestrix.jobs`.

#### Why `jobId` as the Partition Key?
- **Strict Per-Job FIFO Ordering:** Kafka hashes the message key using the default Murmur2 partitioner:
  $$\text{partition} = \text{murmur2}(\text{key}) \pmod{\text{numPartitions}}$$
  By assigning `key = jobId`, all lifecycle events associated with a specific job (such as `JOB_SUBMITTED`, and in future phases `JOB_CANCELLED`, `JOB_COMPLETED`, or `JOB_RETRY`) are guaranteed to map to the exact same partition.
- **Consumer Concurrency Safety:** Within a Kafka consumer group, a partition is assigned to at most one worker thread. Because all events for a given job reside in the same partition, a single worker instance processes the events in chronological order, eliminating concurrent race conditions on the same job entity across worker nodes.
- **Uniform Distribution:** Because job IDs are randomly distributed UUIDs (v4 / v7), the Murmur2 hash produces a uniform distribution across all partitions, preventing partition hot spots.

#### Alternatives Rejected:
- **Random UUID as key:** Breaks per-job FIFO ordering; events for the same job would land on different partitions and could be consumed out-of-order by different workers.
- **`tenantId` as key:** Causes severe hot-spotting (a high-volume tenant saturates one partition while other partitions sit idle; limits maximum consumer parallelism for that tenant to 1 worker).
- **`jobType` as key:** Causes unbalanced partitions and bottlenecks for popular job types.

---

### 2. Baseline Partition Count: 6 Partitions
We configure an initial baseline of **6 partitions** for `orchestrix.jobs` in local development and standard configurations.

#### Why 6 Partitions?
1. **Parallelism Ceiling:** In Kafka, the maximum number of active consumers in a single consumer group equals the number of partitions. A 6-partition topic allows up to 6 worker instances (or worker consumer threads) to process jobs in parallel.
2. **Resource Efficiency:** Over-partitioning (e.g. 100+ partitions on a single-node local broker) wastes file handles, increases end-to-end latency, and increases leader election overhead during broker restarts.
3. **Divisibility:** 6 divides evenly into 1, 2, 3, or 6 worker instances, allowing clean round-robin partition assignments during worker scaling.

---

### 3. Future Scaling Implications
- **Increasing Partitions:** If worker throughput requires more than 6 parallel consumers, the partition count can be increased (e.g., to 12 or 24) using Kafka administrative tools.
- **Key Hashing Invariant:** When partition count is increased, newly calculated Murmur2 hashes will map keys to new partitions. In-flight jobs whose events span the partition count change could temporarily experience partition switching; therefore, partition resizing must be performed during maintenance or quiesced intervals.
