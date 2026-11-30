-- Five fictional deleted assets for the demo household, deleted at different times, so the
-- "Deleted assets" view shows items at different points of the 90-day restore period.
-- The oldest is close to its permanent removal; each is removed when its own 90 days are over.
INSERT INTO asset (id, name, product, catalog_product_id, category, nickname, brand, model, color, location,
                   serial_number, purchased_on, purchase_price, purchase_currency, purchase_source, recurring_service, notes,
                   specifications, deleted_at)
SELECT ('a0000000-0000-4000-8000-0000000000' || lpad(n::text, 2, '0'))::uuid, product, product, catalog_id, category, nickname,
       brand, model, color, location, 'DEMO-D' || lpad((n - 20)::text, 2, '0'), CURRENT_DATE - age_days, price, 'INR', source,
       false, notes, '{}'::jsonb, now() - make_interval(days => deleted_days)
FROM (VALUES
  (21, 'Earbuds', 'earbuds', 'Mobile & wearables', 'Gym earbuds', 'boAt', 'Airdopes 141', 'Black', 'Gym bag', 420, 1299, 'Amazon', 'Lost on a trip.', 5),
  (22, 'Mixer grinder', 'mixer-grinder', 'Small kitchen appliances', 'Old mixer', 'Preethi', 'Blue Leaf', 'White', 'Kitchen', 1600, 3499, 'Local dealer', 'Given away.', 20),
  (23, 'Wi-Fi router', 'router', 'Computing & networking', 'Old router', 'TP-Link', 'Archer C6', 'Black', 'Hall', 1200, 2499, 'Flipkart', 'Replaced by the provider.', 45),
  (24, 'Air cooler', 'air-cooler', 'Cooling, heating & air', 'Balcony cooler', 'Symphony', 'Diet 12T', 'White', 'Balcony', 1400, 5999, 'Vijay Sales', 'Sold.', 70),
  (25, 'Smartwatch', 'smartwatch', 'Mobile & wearables', 'Old watch', 'Noise', 'ColorFit Pro 4', 'Grey', 'Drawer', 900, 2999, 'Amazon', 'Strap broken; exchanged.', 85)
) AS demo(n, product, catalog_id, category, nickname, brand, model, color, location, age_days, price, source, notes, deleted_days)
ON CONFLICT (id) DO NOTHING;
