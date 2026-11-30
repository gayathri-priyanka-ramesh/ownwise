-- Replaces every saved record with a fictional demo household: 15 common assets across categories,
-- several of the same type, with parts, warranties, service visits, replacements and recurring service.
-- Dates are relative to the day this migration runs, so warranties and due dates look current.
DELETE FROM part_action;
DELETE FROM warranty;
DELETE FROM service_event;
DELETE FROM asset_image;
DELETE FROM asset_part;
DELETE FROM confirmation;
DELETE FROM asset;

INSERT INTO asset (id, name, product, catalog_product_id, category, nickname, brand, model, color, location,
                   serial_number, purchased_on, purchase_price, purchase_currency, purchase_source, recurring_service, notes, specifications)
SELECT ('a0000000-0000-4000-8000-0000000000' || lpad(n::text, 2, '0'))::uuid, product, product, catalog_id, category, nickname,
       brand, model, color, location, 'DEMO-' || lpad(n::text, 3, '0'), CURRENT_DATE - age_days, price, 'INR', source, recurring, notes,
       specs::jsonb
FROM (VALUES
  (1,  'Smartphone', 'smartphone', 'Mobile & wearables', 'Priya''s phone', 'Samsung', 'Galaxy S24', 'Black', 'With Priya', 310, 74999, 'Croma', false,
       'Battery replaced under warranty.', '{"Storage":"256 GB","Memory (RAM)":"8 GB","Rear camera":"50 MP","Battery capacity":"4000 mAh","Display size":"6.2 in","Water and dust resistance":"IP68"}'),
  (2,  'Smartphone', 'smartphone', 'Mobile & wearables', 'Dad''s phone', 'Xiaomi', 'Redmi Note 13', 'Blue', 'With Dad', 520, 18999, 'Flipkart', false,
       NULL, '{"Storage":"128 GB","Memory (RAM)":"6 GB","Battery capacity":"5000 mAh"}'),
  (3,  'Laptop', 'laptop', 'Computing & networking', 'Juniper', 'Dell', 'Inspiron 15', 'Silver', 'Study', 650, 62990, 'Amazon', false,
       'Three-year onsite warranty.', '{"Processor":"Intel Core i5-1335U","Memory (RAM)":"16 GB","Storage":"512 GB","Display size":"15.6 in"}'),
  (4,  'Television', 'television', 'TV & entertainment', 'Living room TV', 'Sony', 'Bravia X75L', 'Black', 'Living room', 400, 58990, 'Reliance Digital', false,
       NULL, '{"Display size":"55 in","Resolution":"4K","Panel type":"LED","Smart OS":"Google TV"}'),
  (5,  'Refrigerator', 'refrigerator', 'Large kitchen appliances', 'Kitchen fridge', 'LG', 'GL-I292RPZX', 'Steel', 'Kitchen', 900, 28490, 'Vijay Sales', false,
       NULL, '{"Capacity":"260 L","Door type":"Double door","Defrost":"Frost free","BEE star rating":"3"}'),
  (6,  'Washing machine', 'washing-machine', 'Laundry & cleaning', 'Cedar', 'Bosch', 'WAJ2416SIN', 'White', 'Utility', 760, 33990, 'Croma', true,
       NULL, '{"Capacity":"7 kg","Load type":"Front load","Automation":"Fully automatic","Spin speed":"1200 rpm"}'),
  (7,  'Split air conditioner', 'split-ac', 'Cooling, heating & air', 'Bedroom AC', 'Voltas', '183V Vectra', 'White', 'Bedroom', 600, 36990, 'Croma', true,
       'Serviced before every summer.', '{"Capacity":"1.5 ton","BEE star rating":"3","Inverter technology":"Yes","Refrigerant":"R32"}'),
  (8,  'Split air conditioner', 'split-ac', 'Cooling, heating & air', 'Hall AC', 'Daikin', 'FTKF35', 'White', 'Hall', 1100, 41500, 'Local dealer', true,
       NULL, '{"Capacity":"1 ton","BEE star rating":"5","Inverter technology":"Yes"}'),
  (9,  'Water purifier', 'water-purifier', 'Water & plumbing', 'Kitchen purifier', 'Kent', 'Grand Plus', 'White', 'Kitchen', 480, 15999, 'Amazon', true,
       'Filters changed twice a year.', '{"Purification":"RO+UV+UF","Capacity":"8 L"}'),
  (10, 'Geyser', 'geyser', 'Water & plumbing', 'Bathroom geyser', 'Racold', 'Eterno Pro', 'White', 'Bathroom', 830, 8499, 'Local dealer', true,
       NULL, '{"Capacity":"15 L","Geyser type":"Storage","Power":"2000 W"}'),
  (11, 'Ceiling fan', 'ceiling-fan', 'Cooling, heating & air', 'Bedroom fan', 'Havells', 'Stealth Air', 'Brown', 'Bedroom', 200, 5490, 'Amazon', false,
       NULL, '{"Sweep":"1200 mm","Motor type":"BLDC"}'),
  (12, 'Ceiling fan', 'ceiling-fan', 'Cooling, heating & air', 'Hall fan', 'Crompton', 'Energion HS', 'White', 'Hall', 1300, 3299, 'Local dealer', false,
       NULL, '{"Sweep":"1200 mm","Motor type":"BLDC"}'),
  (13, 'Scooter', 'scooter', 'Vehicles', 'Amber', 'Honda', 'Activa 6G', 'Red', 'Garage', 700, 82500, 'Showroom', true,
       NULL, '{"Engine capacity":"110 cc","Fuel":"Petrol","Mileage":"50 km/l","Registration number":"TN 00 DM 0001"}'),
  (14, 'Car', 'car', 'Vehicles', 'Family car', 'Maruti Suzuki', 'Swift VXi', 'Grey', 'Garage', 1500, 689000, 'Showroom', true,
       NULL, '{"Fuel":"Petrol","Transmission":"Manual","Engine capacity":"1197 cc","Registration number":"TN 00 DM 0002"}'),
  (15, 'Bicycle', 'bicycle', 'Vehicles', 'Indigo', 'Hero', 'Sprint Pro', 'Blue', 'Garage', 300, 9800, 'Decathlon', true,
       NULL, '{"Frame size":"M","Gears":"21","Cycle type":"Mountain"}')
) AS demo(n, product, catalog_id, category, nickname, brand, model, color, location, age_days, price, source, recurring, notes, specs);

-- Parts. removed_days marks a part that was later replaced; predecessor links its replacement to it.
INSERT INTO asset_part (id, asset_id, name, position, brand, purchase_price, purchase_currency, installed_on, removed_on, predecessor_id)
SELECT ('b0000000-0000-4000-8000-0000000000' || lpad(p::text, 2, '0'))::uuid,
       ('a0000000-0000-4000-8000-0000000000' || lpad(a::text, 2, '0'))::uuid, name, position, brand, price,
       CASE WHEN price IS NULL THEN NULL ELSE 'INR' END, CURRENT_DATE - installed_days,
       CASE WHEN removed_days IS NULL THEN NULL ELSE CURRENT_DATE - removed_days END, NULL
FROM (VALUES
  (1, 1, 'Battery', NULL, 'Samsung', NULL, 310, 40),
  (2, 1, 'Battery', NULL, 'Samsung', 3200, 40, NULL),
  (3, 1, 'Display', NULL, 'Samsung', NULL, 310, NULL),
  (4, 3, 'Battery', NULL, 'Dell', NULL, 650, NULL),
  (5, 3, 'Cooling fan', NULL, NULL, NULL, 650, NULL),
  (6, 4, 'Panel', NULL, 'Sony', NULL, 400, NULL),
  (7, 5, 'Compressor', NULL, 'LG', NULL, 900, NULL),
  (8, 5, 'Door gasket', NULL, NULL, NULL, 900, NULL),
  (9, 6, 'Inlet valve', NULL, NULL, NULL, 760, NULL),
  (10, 6, 'Drum', NULL, NULL, NULL, 760, NULL),
  (11, 6, 'Motor', NULL, 'Bosch', NULL, 760, NULL),
  (12, 7, 'Compressor', 'Outdoor unit', 'Voltas', NULL, 600, NULL),
  (13, 7, 'PCB', 'Indoor unit', NULL, NULL, 600, NULL),
  (14, 8, 'Compressor', 'Outdoor unit', 'Daikin', NULL, 1100, NULL),
  (15, 9, 'Sediment filter', 'First stage', 'Kent', NULL, 480, 120),
  (16, 9, 'Sediment filter', 'First stage', 'Kent', 450, 120, NULL),
  (17, 9, 'RO membrane', NULL, 'Kent', NULL, 480, NULL),
  (18, 10, 'Heating element', NULL, NULL, NULL, 830, NULL),
  (19, 10, 'Inner tank', NULL, 'Racold', NULL, 830, NULL),
  (20, 12, 'Capacitor', NULL, NULL, NULL, 1300, 90),
  (21, 12, 'Capacitor', NULL, NULL, 150, 90, NULL),
  (22, 13, 'Battery', NULL, 'Honda', NULL, 700, 60),
  (23, 13, 'Battery', NULL, 'Exide', 1450, 60, NULL),
  (24, 13, 'Tyres', 'Rear', 'MRF', NULL, 700, NULL),
  (25, 14, 'Battery', NULL, 'Exide', NULL, 1500, 420),
  (26, 14, 'Battery', NULL, 'Amaron', 5200, 420, NULL),
  (27, 14, 'Tyres', NULL, 'MRF', NULL, 1500, NULL),
  (28, 14, 'Brake pads', 'Front', NULL, NULL, 1500, NULL),
  (29, 15, 'Chain', NULL, NULL, NULL, 300, NULL),
  (30, 15, 'Brake pads', NULL, NULL, NULL, 300, NULL)
) AS part(p, a, name, position, brand, price, installed_days, removed_days);

UPDATE asset_part AS replacement SET predecessor_id = ('b0000000-0000-4000-8000-0000000000' || lpad(link.old::text, 2, '0'))::uuid
FROM (VALUES (2, 1), (16, 15), (21, 20), (23, 22), (26, 25)) AS link(new, old)
WHERE replacement.id = ('b0000000-0000-4000-8000-0000000000' || lpad(link.new::text, 2, '0'))::uuid;

-- Warranties: one for the whole product (the one voice answers from), plus longer ones on specific parts.
INSERT INTO warranty (asset_id, part_id, label, primary_coverage, provider, starts_on, expires_on)
SELECT ('a0000000-0000-4000-8000-0000000000' || lpad(a::text, 2, '0'))::uuid,
       CASE WHEN p IS NULL THEN NULL ELSE ('b0000000-0000-4000-8000-0000000000' || lpad(p::text, 2, '0'))::uuid END,
       label, p IS NULL, provider, CURRENT_DATE - start_days, CURRENT_DATE - start_days + length_days
FROM (VALUES
  (1, NULL, 'Whole product', 'Samsung', 310, 365),
  (1, 2, 'Battery', 'Samsung Service Centre', 40, 180),
  (2, NULL, 'Whole product', 'Xiaomi', 520, 365),
  (3, NULL, 'Whole product', 'Dell', 650, 1095),
  (3, 4, 'Battery', 'Dell', 650, 365),
  (4, NULL, 'Whole product', 'Sony', 400, 365),
  (4, 6, 'Panel', 'Sony', 400, 1095),
  (5, NULL, 'Whole product', 'LG', 900, 365),
  (5, 7, 'Compressor', 'LG', 900, 3650),
  (6, NULL, 'Whole product', 'Bosch', 760, 730),
  (6, 11, 'Motor', 'Bosch', 760, 3650),
  (7, NULL, 'Whole product', 'Voltas', 600, 365),
  (7, 12, 'Compressor', 'Voltas', 600, 1825),
  (8, NULL, 'Whole product', 'Daikin', 1100, 365),
  (8, 14, 'Compressor', 'Daikin', 1100, 1825),
  (9, NULL, 'Whole product', 'Kent', 480, 365),
  (10, NULL, 'Whole product', 'Racold', 830, 730),
  (10, 19, 'Inner tank', 'Racold', 830, 1825),
  (11, NULL, 'Whole product', 'Havells', 200, 1095),
  (12, NULL, 'Whole product', 'Crompton', 1300, 730),
  (13, NULL, 'Whole product', 'Honda', 700, 1095),
  (13, 23, 'Battery', 'Exide', 60, 730),
  (14, NULL, 'Whole product', 'Maruti Suzuki', 1500, 1095),
  (14, 26, 'Battery', 'Amaron', 420, 1095),
  (15, NULL, 'Whole product', 'Hero', 300, 365)
) AS cover(a, p, label, provider, start_days, length_days);

-- Service visits. General services carry the next due date; next_days is counted from today (negative = overdue).
INSERT INTO service_event (id, asset_id, completed_on, next_on, description, general_service, provider, total_cost, cost_currency)
SELECT ('c0000000-0000-4000-8000-0000000000' || lpad(e::text, 2, '0'))::uuid,
       ('a0000000-0000-4000-8000-0000000000' || lpad(a::text, 2, '0'))::uuid, CURRENT_DATE - done_days,
       CASE WHEN next_days IS NULL THEN NULL ELSE CURRENT_DATE + next_days END, description, general, provider, cost,
       CASE WHEN cost IS NULL THEN NULL ELSE 'INR' END
FROM (VALUES
  (1, 7, 380, -200, 'Wet service: filters and coils cleaned', true, 'CoolCare Services', 699),
  (2, 7, 195, -15, 'Service and indoor PCB repair', true, 'CoolCare Services', 2499),
  (3, 7, 20, 160, 'Pre-summer service: filters and coils cleaned, gas pressure checked', true, 'CoolCare Services', 799),
  (4, 8, 400, -220, 'General service', true, 'Daikin service', 899),
  (5, 9, 300, -120, 'Filter check and tank cleaning', true, 'Kent service', 500),
  (6, 9, 120, 60, 'Sediment filter replaced, membrane inspected', true, 'Kent service', 950),
  (7, 10, 100, 265, 'Descaling and anode check', true, 'Local plumber', 600),
  (8, 6, 150, 215, 'Drum cleaned and inlet valve repaired', true, 'Bosch service', 1250),
  (9, 13, 420, -240, 'Second free service', true, 'Honda showroom', 0),
  (10, 13, 235, -55, 'Paid service: oil change and brake adjustment', true, 'Honda showroom', 980),
  (11, 13, 60, 120, 'Paid service and battery replacement', true, 'Honda showroom', 2350),
  (12, 14, 790, -425, 'Annual service', true, 'Maruti service centre', 5400),
  (13, 14, 420, -55, 'Annual service and battery replacement', true, 'Maruti service centre', 11200),
  (14, 14, 50, 315, 'Annual service: oil, filters and wheel alignment', true, 'Maruti service centre', 6800),
  (15, 15, 90, 90, 'Chain lubricated and brakes adjusted', true, 'Cycle shop', 250),
  (16, 1, 40, NULL, 'Battery replaced under warranty', false, 'Samsung Service Centre', 3200),
  (17, 12, 90, NULL, 'Capacitor replaced', false, 'Electrician', 350),
  (18, 3, 210, NULL, 'Cooling fan cleaned and thermal paste renewed', false, 'Laptop clinic', 900)
) AS visit(e, a, done_days, next_days, description, general, provider, cost);

-- What was done to which part at each visit; a replacement names the part that took its place.
INSERT INTO part_action (asset_id, event_id, part_id, action, successor_id, charge, charge_currency)
SELECT ('a0000000-0000-4000-8000-0000000000' || lpad(a::text, 2, '0'))::uuid,
       ('c0000000-0000-4000-8000-0000000000' || lpad(e::text, 2, '0'))::uuid,
       ('b0000000-0000-4000-8000-0000000000' || lpad(p::text, 2, '0'))::uuid, action,
       CASE WHEN successor IS NULL THEN NULL ELSE ('b0000000-0000-4000-8000-0000000000' || lpad(successor::text, 2, '0'))::uuid END,
       charge, CASE WHEN charge IS NULL THEN NULL ELSE 'INR' END
FROM (VALUES
  (7, 2, 13, 'repaired', NULL, 1800),
  (9, 6, 15, 'replaced', 16, 450),
  (9, 6, 17, 'inspected', NULL, NULL),
  (10, 7, 18, 'cleaned', NULL, NULL),
  (6, 8, 10, 'cleaned', NULL, NULL),
  (6, 8, 9, 'repaired', NULL, 650),
  (13, 11, 22, 'replaced', 23, 1450),
  (14, 13, 25, 'replaced', 26, 5200),
  (14, 13, 28, 'inspected', NULL, NULL),
  (15, 15, 29, 'cleaned', NULL, NULL),
  (1, 16, 1, 'replaced', 2, 3200),
  (12, 17, 20, 'replaced', 21, 150),
  (3, 18, 5, 'cleaned', NULL, NULL)
) AS work(a, e, p, action, successor, charge);
