-- Older assets (seed rows and pre-catalog voice additions) used free-text categories such as
-- 'Vehicle' or none at all, so category searches like "show my vehicles" missed them.
-- Map any non-catalog category onto the catalog category of a product named in the asset's label.
WITH catalog(word, category) AS (VALUES
  ('scooter', 'Vehicles & cycles'), ('motor scooter', 'Vehicles & cycles'), ('car', 'Vehicles & cycles'),
  ('bicycle', 'Vehicles & cycles'), ('bike', 'Vehicles & cycles'), ('cycle', 'Vehicles & cycles'),
  ('wet grinder', 'Kitchen appliances'), ('mixer grinder', 'Kitchen appliances'), ('mixie', 'Kitchen appliances'),
  ('refrigerator', 'Kitchen appliances'), ('fridge', 'Kitchen appliances'),
  ('water purifier', 'Water & plumbing'), ('purifier', 'Water & plumbing'), ('borewell pump', 'Water & plumbing'),
  ('pressure pump', 'Water & plumbing'),
  ('air conditioner', 'Cooling & heating'), ('ac', 'Cooling & heating'), ('ceiling fan', 'Cooling & heating'),
  ('fan', 'Cooling & heating'), ('geyser', 'Cooling & heating'), ('water heater', 'Cooling & heating'),
  ('washing machine', 'Laundry & cleaning'), ('washer', 'Laundry & cleaning'), ('dishwasher', 'Laundry & cleaning'),
  ('vacuum cleaner', 'Laundry & cleaning'), ('vacuum', 'Laundry & cleaning'),
  ('mobile phone', 'Electronics & computing'), ('phone', 'Electronics & computing'), ('smartphone', 'Electronics & computing'),
  ('laptop', 'Electronics & computing'), ('notebook', 'Electronics & computing'), ('television', 'Electronics & computing'),
  ('tv', 'Electronics & computing'),
  ('inverter', 'Power & backup'), ('ups', 'Power & backup'), ('solar power system', 'Power & backup'),
  ('office chair', 'Furniture & fixtures'), ('wardrobe', 'Furniture & fixtures'), ('sofa', 'Furniture & fixtures'),
  ('couch', 'Furniture & fixtures'),
  ('cordless drill', 'Tools & garden'), ('drill', 'Tools & garden'), ('pressure washer', 'Tools & garden'),
  ('lawn mower', 'Tools & garden'),
  ('sewing machine', 'Other / Custom'), ('aquarium', 'Other / Custom'), ('telescope', 'Other / Custom')
), categories(name) AS (SELECT DISTINCT category FROM catalog),
inferred AS (
  SELECT DISTINCT ON (a.id) a.id, c.category
  FROM asset a JOIN catalog c
    ON lower(concat_ws(' ', a.product, a.name, a.legacy_label)) ~ ('(^|[^a-z])' || c.word || 's?($|[^a-z])')
  WHERE a.category IS NULL OR a.category NOT IN (SELECT name FROM categories)
  ORDER BY a.id, length(c.word) DESC
)
UPDATE asset SET category = inferred.category FROM inferred WHERE asset.id = inferred.id;

UPDATE asset SET category = 'Vehicles & cycles' WHERE category IN ('Vehicle', 'Vehicles');
UPDATE asset SET category = 'Electronics & computing' WHERE category = 'Electronics';
