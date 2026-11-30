CREATE TABLE warranty (
    asset_id uuid PRIMARY KEY REFERENCES asset(id),
    expires_on date NOT NULL,
    version bigint NOT NULL DEFAULT 1 CHECK (version >= 1)
);
