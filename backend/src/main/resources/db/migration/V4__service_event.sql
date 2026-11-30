CREATE TABLE service_event (
    id uuid PRIMARY KEY,
    asset_id uuid NOT NULL REFERENCES asset(id),
    completed_on date NOT NULL,
    next_on date CHECK (next_on >= completed_on),
    description varchar(500),
    entry_order bigint GENERATED ALWAYS AS IDENTITY UNIQUE
);
CREATE INDEX service_event_history ON service_event (asset_id, completed_on DESC, entry_order DESC);
