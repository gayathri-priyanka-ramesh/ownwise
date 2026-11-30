CREATE TABLE asset_image (
    asset_id uuid PRIMARY KEY REFERENCES asset(id),
    content bytea NOT NULL CHECK (octet_length(content) BETWEEN 1 AND 5242880)
);
