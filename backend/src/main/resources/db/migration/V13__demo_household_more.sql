-- Extends the fictional demo household so every category has at least two assets and several have
-- enough to scroll (mobile, small kitchen, cooling). Some products repeat (phones, laptops, geysers).
-- Includes expired and running warranties, part replacements, one-off repairs and recurring services,
-- some of them overdue. Dates are relative to the day this migration runs.
INSERT INTO asset (id, name, product, catalog_product_id, category, nickname, brand, model, color, location,
                   serial_number, purchased_on, purchase_price, purchase_currency, purchase_source, recurring_service, notes, specifications)
SELECT ('a0000000-0000-4000-8000-0000000000' || lpad(n::text, 2, '0'))::uuid, product, product, catalog_id, category, nickname,
       brand, model, color, location, 'DEMO-' || lpad(n::text, 3, '0'), CURRENT_DATE - age_days, price, 'INR', source, recurring, notes,
       specs::jsonb
FROM (VALUES
  (31, 'Smartphone', 'smartphone', 'Mobile & wearables', 'Mom''s phone', 'Apple', 'iPhone 13', 'Blue', 'With Mom', 800, 59900, 'Apple Store', false,
       'Screen replaced after a fall.', '{"Storage":"128 GB","Memory (RAM)":"4 GB","Display size":"6.1 in"}'),
  (32, 'Tablet', 'tablet', 'Mobile & wearables', 'Family tablet', 'Samsung', 'Galaxy Tab S9 FE', 'Grey', 'Living room', 380, 36999, 'Amazon', false, NULL, '{}'),
  (33, 'Smartwatch', 'smartwatch', 'Mobile & wearables', 'Priya''s watch', 'Apple', 'Watch SE', 'Midnight', 'With Priya', 250, 29900, 'Croma', false, NULL, '{}'),
  (34, 'Earbuds', 'earbuds', 'Mobile & wearables', 'Travel earbuds', 'Sony', 'WF-C700N', 'Black', 'Backpack', 150, 8990, 'Amazon', false, NULL, '{}'),
  (35, 'Laptop', 'laptop', 'Computing & networking', 'Work laptop', 'Lenovo', 'ThinkPad E14', 'Black', 'Study', 420, 71500, 'Lenovo Store', true,
       NULL, '{"Processor":"AMD Ryzen 5 7530U","Memory (RAM)":"16 GB","Storage":"512 GB","Display size":"14 in"}'),
  (36, 'Wi-Fi router', 'router', 'Computing & networking', 'Home Wi-Fi', 'TP-Link', 'Archer AX23', 'White', 'Hall', 200, 4299, 'Amazon', false, NULL, '{}'),
  (37, 'Soundbar', 'soundbar', 'TV & entertainment', 'Living room soundbar', 'JBL', 'Bar 2.1', 'Black', 'Living room', 390, 21999, 'Reliance Digital', false, NULL, '{}'),
  (38, 'Microwave oven', 'microwave', 'Large kitchen appliances', 'Kitchen microwave', 'IFB', '25SC4', 'Black', 'Kitchen', 1000, 12490, 'Croma', false, NULL, '{}'),
  (39, 'Kitchen chimney', 'chimney', 'Large kitchen appliances', 'Kitchen chimney', 'Faber', 'Hood Zenith', 'Black', 'Kitchen', 560, 16990, 'Local dealer', true,
       'Deep cleaned twice a year.', '{}'),
  (40, 'Mixer grinder', 'mixer-grinder', 'Small kitchen appliances', 'Daily mixer', 'Preethi', 'Zodiac MG218', 'Black', 'Kitchen', 700, 8999, 'Vijay Sales', false, NULL, '{}'),
  (41, 'Wet grinder', 'wet-grinder', 'Small kitchen appliances', 'Idli grinder', 'Elgi', 'Ultra Grind+', 'Red', 'Kitchen', 1200, 7200, 'Local dealer', false, NULL, '{}'),
  (42, 'Electric kettle', 'kettle', 'Small kitchen appliances', 'Tea kettle', 'Prestige', 'PKOSS 1.5', 'Steel', 'Kitchen', 300, 1099, 'Amazon', false, NULL, '{}'),
  (43, 'Air fryer', 'air-fryer', 'Small kitchen appliances', 'Air fryer', 'Philips', 'HD9252', 'Black', 'Kitchen', 180, 8999, 'Amazon', false, NULL, '{}'),
  (44, 'Pressure cooker', 'pressure-cooker', 'Small kitchen appliances', 'Big cooker', 'Hawkins', 'Contura 5L', 'Black', 'Kitchen', 900, 2650, 'Local dealer', false, NULL, '{}'),
  (45, 'Iron', 'iron', 'Laundry & cleaning', 'Steam iron', 'Philips', 'GC1905', 'Blue', 'Utility', 500, 1899, 'Amazon', false, NULL, '{}'),
  (46, 'Vacuum cleaner', 'vacuum-cleaner', 'Laundry & cleaning', 'Hall vacuum', 'Eureka Forbes', 'Quick Clean DX', 'Red', 'Utility', 640, 4499, 'Flipkart', true, NULL, '{}'),
  (47, 'Air cooler', 'air-cooler', 'Cooling, heating & air', 'Terrace cooler', 'Symphony', 'Sumo 75XL', 'White', 'Terrace', 760, 11490, 'Vijay Sales', true, NULL, '{}'),
  (48, 'Room heater', 'room-heater', 'Cooling, heating & air', 'Winter heater', 'Bajaj', 'Majesty RX11', 'White', 'Bedroom', 420, 2399, 'Amazon', false, NULL, '{}'),
  (49, 'Geyser', 'geyser', 'Water & plumbing', 'Kids bathroom geyser', 'AO Smith', 'HSE-VAS 15', 'White', 'Kids bathroom', 380, 9800, 'Local dealer', true,
       NULL, '{"Capacity":"15 L","Geyser type":"Storage"}'),
  (50, 'Home inverter', 'inverter', 'Power & backup', 'Home inverter', 'Luminous', 'Zelio+ 1100', 'White', 'Utility', 900, 6900, 'Local dealer', true, NULL, '{}'),
  (51, 'Inverter battery', 'inverter-battery', 'Power & backup', 'Inverter battery', 'Exide', 'InvaTubular 150Ah', 'Black', 'Utility', 900, 13500, 'Local dealer', true,
       'Water level checked every six months.', '{}'),
  (52, 'CCTV system', 'cctv', 'Security & smart home', 'Gate cameras', 'CP Plus', '4-channel kit', 'White', 'Gate', 500, 14500, 'Local dealer', true, NULL, '{}'),
  (53, 'Smart lock', 'smart-lock', 'Security & smart home', 'Main door lock', 'Yale', 'YDME 100', 'Black', 'Main door', 260, 11999, 'Amazon', false, NULL, '{}'),
  (54, 'Trimmer', 'trimmer', 'Personal care & health', 'Dad''s trimmer', 'Philips', 'BT3221', 'Black', 'Bathroom', 450, 1499, 'Amazon', false, NULL, '{}'),
  (55, 'Blood pressure monitor', 'bp-monitor', 'Personal care & health', 'BP monitor', 'Omron', 'HEM-7120', 'White', 'Medicine shelf', 620, 1890, 'Apollo Pharmacy', false, NULL, '{}'),
  (56, 'Mattress', 'mattress', 'Furniture & fixtures', 'Master bed mattress', 'Sleepwell', 'Ortho Pro', 'White', 'Master bedroom', 1100, 18500, 'Local dealer', false, NULL, '{}'),
  (57, 'Office chair', 'office-chair', 'Furniture & fixtures', 'Study chair', 'Green Soul', 'Jupiter Superb', 'Black', 'Study', 400, 9990, 'Amazon', false, NULL, '{}'),
  (58, 'Treadmill', 'treadmill', 'Tools, garden & fitness', 'Home treadmill', 'PowerMax', 'TDM-98', 'Black', 'Balcony', 520, 24990, 'Amazon', true, NULL, '{}'),
  (59, 'Drill', 'drill', 'Tools, garden & fitness', 'Tool kit drill', 'Bosch', 'GSB 500 RE', 'Blue', 'Store room', 800, 3299, 'Amazon', false, NULL, '{}'),
  (60, 'Aquarium', 'aquarium', 'Other / Custom', 'Hall aquarium', 'Sobo', '2 ft tank', 'Clear', 'Hall', 300, 6500, 'Local aquarium shop', true, 'Cleaned every month.', '{}'),
  (61, 'Telescope', 'telescope', 'Other / Custom', 'Terrace telescope', 'Celestron', 'AstroMaster 70AZ', 'Black', 'Store room', 700, 12999, 'Amazon', false, NULL, '{}')
) AS demo(n, product, catalog_id, category, nickname, brand, model, color, location, age_days, price, source, recurring, notes, specs)
ON CONFLICT (id) DO NOTHING;

-- Parts. removed_days marks a part that was later replaced.
INSERT INTO asset_part (id, asset_id, name, brand, purchase_price, purchase_currency, installed_on, removed_on, predecessor_id)
SELECT ('b0000000-0000-4000-8000-0000000000' || lpad(p::text, 2, '0'))::uuid,
       ('a0000000-0000-4000-8000-0000000000' || lpad(a::text, 2, '0'))::uuid, name, brand, price,
       CASE WHEN price IS NULL THEN NULL ELSE 'INR' END, CURRENT_DATE - installed_days,
       CASE WHEN removed_days IS NULL THEN NULL ELSE CURRENT_DATE - removed_days END, NULL
FROM (VALUES
  (41, 38, 'Magnetron', 'IFB', NULL, 1000, NULL),
  (42, 39, 'Filter', 'Faber', NULL, 560, 100),
  (43, 39, 'Filter', 'Faber', 850, 100, NULL),
  (46, 58, 'Motor', 'PowerMax', NULL, 520, NULL),
  (47, 58, 'Running belt', NULL, NULL, 520, 150),
  (48, 58, 'Running belt', 'PowerMax', 2200, 150, NULL),
  (49, 60, 'Filter pump', 'Sobo', NULL, 300, NULL),
  (50, 47, 'Cooling pads', NULL, NULL, 760, 200),
  (51, 47, 'Cooling pads', 'Symphony', 600, 200, NULL),
  (52, 35, 'Battery', 'Lenovo', NULL, 420, NULL),
  (53, 49, 'Heating element', NULL, NULL, 380, NULL)
) AS part(p, a, name, brand, price, installed_days, removed_days)
ON CONFLICT (id) DO NOTHING;

UPDATE asset_part AS replacement SET predecessor_id = ('b0000000-0000-4000-8000-0000000000' || lpad(link.old::text, 2, '0'))::uuid
FROM (VALUES (43, 42), (48, 47), (51, 50)) AS link(new, old)
WHERE replacement.id = ('b0000000-0000-4000-8000-0000000000' || lpad(link.new::text, 2, '0'))::uuid AND replacement.predecessor_id IS NULL;

-- Warranties counted from the purchase day; several have already expired.
INSERT INTO warranty (asset_id, part_id, label, primary_coverage, provider, starts_on, expires_on)
SELECT ('a0000000-0000-4000-8000-0000000000' || lpad(a::text, 2, '0'))::uuid,
       CASE WHEN p IS NULL THEN NULL ELSE ('b0000000-0000-4000-8000-0000000000' || lpad(p::text, 2, '0'))::uuid END,
       label, p IS NULL, provider, CURRENT_DATE - start_days, CURRENT_DATE - start_days + length_days
FROM (VALUES
  (31, NULL, 'Whole product', 'Apple', 800, 365), (32, NULL, 'Whole product', 'Samsung', 380, 365),
  (33, NULL, 'Whole product', 'Apple', 250, 365), (34, NULL, 'Whole product', 'Sony', 150, 365),
  (35, NULL, 'Whole product', 'Lenovo', 420, 1095), (35, 52, 'Battery', 'Lenovo', 420, 365),
  (36, NULL, 'Whole product', 'TP-Link', 200, 1095), (37, NULL, 'Whole product', 'JBL', 390, 365),
  (38, NULL, 'Whole product', 'IFB', 1000, 365), (38, 41, 'Magnetron', 'IFB', 1000, 1095),
  (39, NULL, 'Whole product', 'Faber', 560, 730), (40, NULL, 'Whole product', 'Preethi', 700, 730),
  (41, NULL, 'Whole product', 'Elgi', 1200, 730), (42, NULL, 'Whole product', 'Prestige', 300, 365),
  (43, NULL, 'Whole product', 'Philips', 180, 730), (44, NULL, 'Whole product', 'Hawkins', 900, 1825),
  (45, NULL, 'Whole product', 'Philips', 500, 730), (46, NULL, 'Whole product', 'Eureka Forbes', 640, 365),
  (47, NULL, 'Whole product', 'Symphony', 760, 365), (48, NULL, 'Whole product', 'Bajaj', 420, 730),
  (49, NULL, 'Whole product', 'AO Smith', 380, 730), (50, NULL, 'Whole product', 'Luminous', 900, 730),
  (51, NULL, 'Whole product', 'Exide', 900, 1095), (52, NULL, 'Whole product', 'CP Plus', 500, 365),
  (53, NULL, 'Whole product', 'Yale', 260, 730), (54, NULL, 'Whole product', 'Philips', 450, 730),
  (55, NULL, 'Whole product', 'Omron', 620, 1095), (56, NULL, 'Whole product', 'Sleepwell', 1100, 3650),
  (57, NULL, 'Whole product', 'Green Soul', 400, 365), (58, NULL, 'Whole product', 'PowerMax', 520, 365),
  (58, 46, 'Motor', 'PowerMax', 520, 1095), (59, NULL, 'Whole product', 'Bosch', 800, 365),
  (61, NULL, 'Whole product', 'Celestron', 700, 730)
) AS cover(a, p, label, provider, start_days, length_days)
WHERE EXISTS (SELECT 1 FROM asset WHERE id = ('a0000000-0000-4000-8000-0000000000' || lpad(a::text, 2, '0'))::uuid)
  AND NOT EXISTS (SELECT 1 FROM warranty w WHERE w.asset_id = ('a0000000-0000-4000-8000-0000000000' || lpad(a::text, 2, '0'))::uuid
                  AND w.label = cover.label);

-- Service visits. General services carry the next due date; next_days is counted from today (negative = overdue).
INSERT INTO service_event (id, asset_id, completed_on, next_on, description, general_service, provider, total_cost, cost_currency)
SELECT ('c0000000-0000-4000-8000-0000000000' || lpad(e::text, 2, '0'))::uuid,
       ('a0000000-0000-4000-8000-0000000000' || lpad(a::text, 2, '0'))::uuid, CURRENT_DATE - done_days,
       CASE WHEN next_days IS NULL THEN NULL ELSE CURRENT_DATE + next_days END, description, general, provider, cost, 'INR'
FROM (VALUES
  (31, 39, 300, -120, 'Deep cleaning of filters and duct', true, 'Faber service', 1200),
  (32, 39, 100, 80, 'Filter replaced and motor cleaned', true, 'Faber service', 1650),
  (33, 47, 200, 165, 'Cooling pads replaced before summer', true, 'Local technician', 900),
  (34, 50, 350, 15, 'Terminals cleaned and load tested', true, 'Luminous service', 400),
  (35, 51, 170, 10, 'Distilled water topped up', true, 'Local electrician', 200),
  (36, 52, 320, -140, 'Lenses cleaned and recorder checked', true, 'CP Plus dealer', 800),
  (37, 58, 150, 30, 'Belt replaced and deck lubricated', true, 'PowerMax service', 2800),
  (38, 60, 30, 0, 'Tank cleaned and filter media changed', true, 'Local aquarium shop', 300),
  (39, 35, 200, 165, 'Annual cleaning and thermal paste renewed', true, 'Lenovo service', 1200),
  (40, 46, 400, -220, 'Dust bag and motor brushes changed', true, 'Eureka Forbes service', 650),
  (41, 49, 120, 245, 'Descaling and element check', true, 'Local plumber', 500),
  (42, 31, 300, NULL, 'Screen replaced after a fall', false, 'Apple authorised service', 14900)
) AS visit(e, a, done_days, next_days, description, general, provider, cost)
ON CONFLICT (id) DO NOTHING;

-- What was done to which part at each visit; a replacement names the part that took its place.
INSERT INTO part_action (asset_id, event_id, part_id, action, successor_id, charge, charge_currency)
SELECT ('a0000000-0000-4000-8000-0000000000' || lpad(a::text, 2, '0'))::uuid,
       ('c0000000-0000-4000-8000-0000000000' || lpad(e::text, 2, '0'))::uuid,
       ('b0000000-0000-4000-8000-0000000000' || lpad(p::text, 2, '0'))::uuid, action,
       CASE WHEN successor IS NULL THEN NULL ELSE ('b0000000-0000-4000-8000-0000000000' || lpad(successor::text, 2, '0'))::uuid END,
       charge, CASE WHEN charge IS NULL THEN NULL ELSE 'INR' END
FROM (VALUES
  (39, 32, 42, 'replaced', 43, 850),
  (47, 33, 50, 'replaced', 51, 600),
  (58, 37, 47, 'replaced', 48, 2200),
  (58, 37, 46, 'inspected', NULL, NULL),
  (60, 38, 49, 'cleaned', NULL, NULL),
  (49, 41, 53, 'cleaned', NULL, NULL)
) AS work(a, e, p, action, successor, charge)
WHERE NOT EXISTS (SELECT 1 FROM part_action done WHERE done.event_id = ('c0000000-0000-4000-8000-0000000000' || lpad(e::text, 2, '0'))::uuid
                  AND done.part_id = ('b0000000-0000-4000-8000-0000000000' || lpad(p::text, 2, '0'))::uuid);
