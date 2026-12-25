-- Migrate timestamp columns to TIMESTAMP WITH TIME ZONE and index expires_at

ALTER TABLE precis.url_shorten
    ALTER COLUMN created_at SET DATA TYPE TIMESTAMP WITH TIME ZONE;

ALTER TABLE precis.url_shorten
    ALTER COLUMN expires_at SET DATA TYPE TIMESTAMP WITH TIME ZONE;

CREATE INDEX IF NOT EXISTS idx_expires_at
    ON precis.url_shorten (expires_at);
