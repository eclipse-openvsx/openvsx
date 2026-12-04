-- CONCURRENTLY, so publishing and other writes go on while the indexes build. Flyway runs a migration
-- of only such statements outside a transaction, which needs its session advisory lock (FlywayConfig).
-- The drops clear an invalid index an interrupted build leaves behind, which IF NOT EXISTS would keep.
-- The display name expression must match NameSimilarityJooqRepository's, or the lookups scan every
-- version.

DROP INDEX CONCURRENTLY IF EXISTS public.extension_version_display_name_trgm_idx;
CREATE INDEX CONCURRENTLY extension_version_display_name_trgm_idx
    ON public.extension_version
    USING gin (lower(btrim(display_name, U&' \00A0\1680\2000\2001\2002\2003\2004\2005\2006\2007\2008\2009\200A\202F\205F\3000')) gin_trgm_ops)
    WHERE active;

DROP INDEX CONCURRENTLY IF EXISTS public.extension_name_trgm_idx;
CREATE INDEX CONCURRENTLY extension_name_trgm_idx
    ON public.extension
    USING gin (lower(name) gin_trgm_ops)
    WHERE active;

-- scan_id makes the walk over a scanner type's threats index-only and orders ties to resume from.
DROP INDEX CONCURRENTLY IF EXISTS public.extension_threat_type_detected_idx;
CREATE INDEX CONCURRENTLY extension_threat_type_detected_idx
    ON public.extension_threat (scanner_type, detected_at DESC, scan_id DESC);
