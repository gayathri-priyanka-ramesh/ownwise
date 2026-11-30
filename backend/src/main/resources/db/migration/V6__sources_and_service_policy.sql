ALTER TABLE asset
    ADD COLUMN purchase_source varchar(160),
    ADD COLUMN recurring_service boolean;

ALTER TABLE part_action
    ADD COLUMN charge numeric(14,2) CHECK (charge >= 0),
    ADD COLUMN charge_currency char(3),
    ADD CHECK ((charge IS NULL) = (charge_currency IS NULL));
