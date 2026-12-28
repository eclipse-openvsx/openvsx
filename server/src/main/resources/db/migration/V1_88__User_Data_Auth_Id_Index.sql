-- Login looks a user up by the provider's auth ID, which survives a rename of the login name.
-- Not unique: earlier renames left several accounts with the same auth ID.
-- CONCURRENTLY, so logins go on while the index builds (see V1_87 for how Flyway runs it).
DROP INDEX CONCURRENTLY IF EXISTS public.user_data_provider_auth_id_idx;
CREATE INDEX CONCURRENTLY user_data_provider_auth_id_idx
    ON public.user_data (provider, auth_id);
