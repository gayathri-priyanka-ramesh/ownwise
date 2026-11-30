// Regenerates the default product pictures in public/catalog/<category-id>/.
// Each tile uses its category's theme colour from the catalog, with an open-licence
// icon fetched from the Iconify API drawn in the centre.
// Run from frontend/: node scripts/catalog-icons.mjs
// Licences and sources are listed in public/catalog/ICONS.md.
import { readFile, writeFile } from 'node:fs/promises';

const ICONS = {
  'air-cooler': 'uix:portable-air-conditioner',
  'air-fryer': 'iconoven:air-fryer',
  'air-purifier': 'iconoven:air-purifier',
  'aquarium': 'uix:aquarium-fish-tank',
  'bed': 'iconoven:bed',
  'bicycle': 'iconoven:bicycle',
  'bp-monitor': 'uix:blood-pressure-monitor',
  'car': 'iconoven:car',
  'category-computing': 'iconoven:desktop-and-laptop',
  'category-cooling-heating': 'iconoven:sun-snow',
  'category-entertainment': 'iconoven:clapperboard',
  'category-furniture': 'iconoven:floor-lamp',
  'category-kitchen-large': 'iconoven:chef-hat',
  'category-kitchen-small': 'iconoven:whisk',
  'category-laundry-cleaning': 'iconoven:laundry-basket',
  'category-mobile': 'iconoven:signal',
  'category-other': 'iconoven:shapes',
  'category-personal-health': 'iconoven:heart-pulse',
  'category-power': 'iconoven:bolt',
  'category-security-smart': 'iconoven:shield-check',
  'category-tools-fitness': 'iconoven:toolbox',
  'category-vehicles': 'iconoven:steering-wheel',
  'category-water': 'iconoven:droplet',
  'cctv': 'iconoven:cctv',
  'ceiling-fan': 'iconoven:ceiling-fan',
  'chimney': 'iconoven:range-hood',
  'coffee-maker': 'iconoven:coffee-maker',
  'custom': 'iconoven:package-plus',
  'dehumidifier': 'iconoven:dehumidifier',
  'desktop': 'iconoven:desktop-tower',
  'dishwasher': 'iconoven:dishwasher',
  'drill': 'iconoven:drill-cordless',
  'dryer': 'iconoven:dryer',
  'e-bike': 'iconoven:e-bike',
  'earbuds': 'iconoven:earbuds',
  'electric-scooter': 'iconoven:scooter-electric',
  'electric-toothbrush': 'iconoven:toothbrush',
  'ev-charger': 'iconoven:ev-charger',
  'exercise-bike': 'iconoven:indoor-cycling',
  'exhaust-fan': 'iconoven:cooling-fan',
  'external-storage': 'iconoven:hard-drive',
  'feature-phone': 'iconoven:feature-phone',
  'fitness-band': 'iconoven:fitness-band',
  'food-processor': 'iconoven:food-processor',
  'gaming-console': 'iconoven:gamepad',
  'garment-steamer': 'uix:garment-steamer',
  'gas-stove': 'uix:cooktop',
  'generator': 'uix:diesel-generator',
  'geyser': 'iconoven:water-heater',
  'hair-dryer': 'iconoven:hair-dryer',
  'induction': 'uix:induction-hob',
  'intercom': 'iconoven:intercom',
  'inverter': 'iconoven:inverter',
  'inverter-battery': 'iconoven:car-battery',
  'iron': 'iconoven:laundry-iron',
  'juicer': 'iconoven:juicer',
  'kettle': 'iconoven:electric-kettle',
  'laptop': 'iconoven:laptop',
  'lawn-mower': 'iconoven:lawn-mower',
  'massager': 'uix:massage-gun',
  'mattress': 'iconoven:mattress',
  'microwave': 'iconoven:microwave',
  'mixer-grinder': 'uix:blender',
  'modular-kitchen': 'uix:kitchen-cabinets',
  'monitor': 'iconoven:monitor',
  'motorcycle': 'iconoven:motorbike',
  'office-chair': 'iconoven:swivel-chair',
  'otg': 'iconoven:toaster-oven',
  'pedestal-fan': 'uix:standing-fan',
  'power-bank': 'iconoven:power-bank',
  'pressure-cooker': 'iconoven:pressure-cooker',
  'pressure-washer': 'iconoven:pressure-washer',
  'printer': 'iconoven:printer',
  'projector': 'iconoven:projector',
  'refrigerator': 'iconoven:fridge',
  'rice-cooker': 'iconoven:rice-cooker',
  'robot-vacuum': 'iconoven:robot-vacuum',
  'room-heater': 'iconoven:space-heater',
  'router': 'iconoven:router',
  'scooter': 'iconoven:scooter',
  'set-top-box': 'uix:set-top-box',
  'sewing-machine': 'iconoven:sewing-machine',
  'smart-lock': 'iconoven:smart-lock',
  'smart-speaker': 'iconoven:smart-speaker',
  'smartphone': 'iconoven:smartphone',
  'smartwatch': 'iconoven:smartwatch',
  'sofa': 'iconoven:sofa',
  'solar-system': 'iconoven:solar-panel',
  'soundbar': 'uix:soundbar',
  'split-ac': 'uix:split-ac-unit',
  'stabilizer': 'uix:battery-voltage',
  'tablet': 'iconoven:tablet',
  'telescope': 'iconoven:telescope',
  'television': 'iconoven:tv-smart',
  'toaster': 'iconoven:toaster',
  'treadmill': 'iconoven:treadmill',
  'trimmer': 'uix:beard-trimmer',
  'ups-computer': 'iconoven:ups-battery',
  'vacuum-cleaner': 'iconoven:vacuum-cleaner',
  'video-doorbell': 'iconoven:doorbell-cam',
  'wardrobe': 'iconoven:wardrobe',
  'washing-machine': 'iconoven:washing-machine',
  'water-dispenser': 'iconoven:water-cooler',
  'water-pump': 'uix:centrifugal-pump',
  'water-purifier': 'uix:water-filter-tap',
  'water-softener': 'uix:water-softener',
  'water-tank': 'uix:water-tank',
  'weighing-scale': 'iconoven:weight-scale',
  'wet-grinder': 'iconoven:mortar-pestle-stone',
  'wifi-camera': 'iconoven:security-camera',
  'window-ac': 'uix:window-air-conditioner',
};

// Pictures live in a folder per catalog category: <category-id>/<product-id>.svg,
// <category-id>/category.svg for the category itself, and other/custom.svg for custom products.
// Each tile is the category's theme colour with the drawing centred; the name is shown by the app, not the picture.
const dir = new URL('../public/catalog/', import.meta.url);
const catalog = JSON.parse(await readFile(new URL('../../backend/src/main/resources/catalog/products-v3.json', import.meta.url), 'utf8'));
const titleCase = text => text.replace(/(^|[\s/(-])([a-z])/g, (_, lead, letter) => lead + letter.toUpperCase());
const paths = { custom: catalog.fallbackImage };
const colours = {};
const labels = { custom: 'Household Item' };
for (const category of catalog.categories) {
  paths[`category-${category.id}`] = category.image;
  colours[`category-${category.id}`] = category.color;
  labels[`category-${category.id}`] = titleCase(category.name);
  if (category.id === 'other') colours.custom = category.color;
  for (const product of category.products) {
    paths[product.id] = product.image;
    colours[product.id] = category.color;
    labels[product.id] = titleCase(product.name);
  }
}

const byPrefix = {};
for (const ref of Object.values(ICONS)) {
  const [prefix, name] = ref.split(':');
  (byPrefix[prefix] ??= new Set()).add(name);
}

const icons = {};
for (const [prefix, names] of Object.entries(byPrefix)) {
  const res = await fetch(`https://api.iconify.design/${prefix}.json?icons=${[...names].join(',')}`);
  if (!res.ok) throw new Error(`${prefix}: HTTP ${res.status}`);
  const data = await res.json();
  for (const name of names) {
    const icon = data.icons?.[name];
    if (!icon) throw new Error(`Missing icon ${prefix}:${name}`);
    icons[`${prefix}:${name}`] = {
      body: icon.body,
      width: icon.width ?? data.width ?? 24,
      height: icon.height ?? data.height ?? 24,
    };
  }
}

for (const [id, ref] of Object.entries(ICONS)) {
  if (!paths[id]) throw new Error(`No catalog image path for ${id}`);
  const file = new URL(paths[id].replace(/^\/catalog\//, ''), dir);
  const { background, ink } = colours[id];
  const { body, width, height } = icons[ref];
  const svg =
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 160 160" role="img" aria-label="${labels[id].replace(/&/g, '&amp;')}">` +
    `<rect width="160" height="160" rx="24" fill="${background}"/>` +
    `<svg x="36" y="36" width="88" height="88" viewBox="0 0 ${width} ${height}" color="${ink}">${body}</svg>` +
    `</svg>\n`;
  await writeFile(file, svg);
}

console.log(`Wrote ${Object.keys(ICONS).length} pictures.`);
