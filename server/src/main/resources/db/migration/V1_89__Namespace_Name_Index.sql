-- CONCURRENTLY, so namespace writes go on while it builds; Flyway runs this migration outside a
-- transaction (see V1_87 and FlywayConfig). The drop clears an invalid index an interrupted build
-- leaves behind.

-- Finds the namespaces whose name resembles a given one with the % operator.
DROP INDEX CONCURRENTLY IF EXISTS public.namespace_name_trgm_idx;
CREATE INDEX CONCURRENTLY namespace_name_trgm_idx
    ON public.namespace
    USING gin (lower(name) gin_trgm_ops);
