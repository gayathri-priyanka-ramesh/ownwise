ALTER TABLE asset
    ADD COLUMN product varchar(160),
    ADD COLUMN nickname varchar(160),
    ADD COLUMN brand varchar(120),
    ADD COLUMN model varchar(120),
    ADD COLUMN color varchar(80),
    ADD COLUMN location varchar(160),
    ADD COLUMN serial_number varchar(160),
    ADD COLUMN purchased_on date,
    ADD COLUMN purchase_price numeric(14,2) CHECK (purchase_price >= 0),
    ADD COLUMN purchase_currency char(3),
    ADD COLUMN notes varchar(2000),
    ADD COLUMN specifications jsonb NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(specifications) = 'object'),
    ADD COLUMN version bigint NOT NULL DEFAULT 1 CHECK (version >= 1),
    ADD COLUMN deleted_at timestamptz,
    ADD COLUMN legacy_label varchar(160),
    ADD CHECK ((purchase_price IS NULL) = (purchase_currency IS NULL));

UPDATE asset SET product = name, legacy_label = name;
UPDATE asset SET product = 'Bicycle', category = 'Vehicles & cycles' WHERE id = '14d05813-048c-4a4b-95fa-9e7908cc7f87';
UPDATE asset SET product = 'Laptop', category = 'Electronics & computing' WHERE id = 'e6607bd7-403b-470e-b641-a3f059f81e45';
UPDATE asset SET product = 'Washing machine', category = 'Laundry & cleaning' WHERE id = '015bcfb9-46ca-4552-af85-54638181a833';
ALTER TABLE asset ALTER COLUMN product SET NOT NULL;

CREATE TABLE asset_part (
    id uuid PRIMARY KEY,
    asset_id uuid NOT NULL REFERENCES asset(id),
    name varchar(160) NOT NULL,
    position varchar(120),
    brand varchar(120),
    model varchar(120),
    specifications jsonb NOT NULL DEFAULT '{}' CHECK (jsonb_typeof(specifications) = 'object'),
    purchase_price numeric(14,2) CHECK (purchase_price >= 0),
    purchase_currency char(3),
    installed_on date,
    removed_on date,
    predecessor_id uuid UNIQUE,
    version bigint NOT NULL DEFAULT 1 CHECK (version >= 1),
    UNIQUE (asset_id, id),
    FOREIGN KEY (asset_id, predecessor_id) REFERENCES asset_part(asset_id, id),
    CHECK (removed_on >= installed_on),
    CHECK ((purchase_price IS NULL) = (purchase_currency IS NULL))
);

ALTER TABLE warranty DROP CONSTRAINT warranty_pkey;
ALTER TABLE warranty
    ADD COLUMN id uuid NOT NULL DEFAULT gen_random_uuid() PRIMARY KEY,
    ADD COLUMN label varchar(160) NOT NULL DEFAULT 'Whole product',
    ADD COLUMN primary_coverage boolean NOT NULL DEFAULT true,
    ADD COLUMN part_id uuid,
    ADD COLUMN provider varchar(160),
    ADD COLUMN starts_on date,
    ADD COLUMN terms varchar(2000),
    ADD FOREIGN KEY (asset_id, part_id) REFERENCES asset_part(asset_id, id),
    ADD CHECK (NOT primary_coverage OR part_id IS NULL),
    ADD CHECK (expires_on >= starts_on);
CREATE UNIQUE INDEX warranty_primary_asset ON warranty(asset_id) WHERE primary_coverage;
CREATE INDEX warranty_asset_lookup ON warranty(asset_id, expires_on);

ALTER TABLE service_event
    ALTER COLUMN description TYPE varchar(2000),
    ADD COLUMN general_service boolean NOT NULL DEFAULT true,
    ADD COLUMN provider varchar(160),
    ADD COLUMN total_cost numeric(14,2) CHECK (total_cost >= 0),
    ADD COLUMN cost_currency char(3),
    ADD UNIQUE (asset_id, id),
    ADD CHECK (general_service OR next_on IS NULL),
    ADD CHECK ((total_cost IS NULL) = (cost_currency IS NULL));

CREATE TABLE part_action (
    asset_id uuid NOT NULL,
    event_id uuid NOT NULL,
    part_id uuid NOT NULL,
    action varchar(12) NOT NULL CHECK (action IN ('inspected', 'cleaned', 'repaired', 'replaced')),
    successor_id uuid,
    PRIMARY KEY (event_id, part_id, action),
    FOREIGN KEY (asset_id, event_id) REFERENCES service_event(asset_id, id),
    FOREIGN KEY (asset_id, part_id) REFERENCES asset_part(asset_id, id),
    FOREIGN KEY (asset_id, successor_id) REFERENCES asset_part(asset_id, id),
    CHECK ((action = 'replaced') = (successor_id IS NOT NULL))
);
