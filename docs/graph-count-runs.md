# Direct-edge count runs

Each keyword-extraction invocation creates a PostgreSQL `graph_count_run` row and
passes its UUID through the extraction tasks. Redis working keys use
`graph:direct:run:{userId:runId}:counts`, `:fragments`, and `:state`.

Redis Lua scripts record each immutable fragment once per run and seal the run
against late writes. Even fragments with no selected phrases are recorded.
Writers require an active run marker, so a late write cannot recreate keys after cleanup.
Sealing checks that all expected fragments are present and saves their evidence
in PostgreSQL. Browser/ingestion failures cannot silently apply a partial run.

Graph formation locks the user's database row. In one database transaction it
creates graph mappings, adds new fragment contributions, records the fragments in
`graph_counted_fragment`, and marks the run `APPLIED`. The durable fragment ledger
also deduplicates fragments encountered in different runs. Existing fragment/node
mappings act as the baseline for data ingested before this change.

`GraphCountsCleanupListener` runs after commit. A separate transaction deletes
only the committed run's three Redis keys and clears its cleanup-pending flag.
Failed cleanup leaves the flag set; repeated deletion is safe. Other runs and
shared graph caches are untouched. The applied-run record is retained.

Every 60 seconds, recovery checks sealed runs awaiting a database snapshot, ready
runs awaiting graph application, and committed runs awaiting cleanup. Configure
`graph.counts.recovery-delay-ms` to change this interval. An unfinished extraction
is deliberately not applied automatically. Its source extraction must be retried;
a run missing expected Redis evidence is reported instead of treated as empty.

The project's existing `spring.jpa.hibernate.ddl-auto=update` creates the two new
tables on startup. Deployments managing schemas externally must add these tables
before enabling the new code. No production data is changed by the tests.

Legacy `graph:direct:counts:{userId}` hashes are not consumed or deleted: their
values may be cumulative totals rather than unapplied deltas. Existing corrupted
totals need a separate rebuild. When intentionally rebuilding graph data from
scratch, clear the count-run and counted-fragment tables along with the graph.
This flow assumes immutable fragment IDs; editing/retracting existing fragment
contributions requires a separate decrement/rebuild operation.

Tests use H2 for real run-ledger transactions and a disposable Redis server on a
random port for Lua/concurrency tests. Set the JVM property `redis.test.executable`
when Redis is not installed at the default Windows path. The graph repositories
are mocked in the transaction tests; these are not a full PostgreSQL ingestion test.
