-- A warranty bought separately (an extended warranty) can record what it cost.
ALTER TABLE warranty
    ADD COLUMN extended boolean NOT NULL DEFAULT false,
    ADD COLUMN price numeric(14, 2),
    ADD COLUMN price_currency varchar(3);
