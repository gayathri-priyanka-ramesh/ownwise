CREATE TABLE asset (
    id uuid PRIMARY KEY,
    name varchar(160) NOT NULL CHECK (name <> '' AND name = btrim(name)),
    category varchar(80),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE confirmation (
    request_id uuid PRIMARY KEY,
    payload_hash text NOT NULL,
    result jsonb NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now()
);
