-- The trace of the request that caused the event (W3C traceparent), so the consumer's work shows up in the same trace.
-- NULL: the event came from a job. Nullable also because the previous version still writes rows during a deployment.
ALTER TABLE outbox ADD COLUMN traceparent varchar(55);
