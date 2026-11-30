import { useContext, useEffect, useId, useRef, useState } from 'react';
import type { FormEvent, ReactNode } from 'react';
import { ActionForm, ActionWorkspace } from './ActionWorkspace';
import { Combo } from './Combo';
import { ProductImageInput, ProductVisual } from './ProductVisual';
import { api, displayDate } from './api';
import type { Asset } from './api';

export type Catalog = {
  version: number;
  requiredProfileFields: string[];
  specificationValueSchema: { type: string; maxLength: number };
  fallbackImage?: string;
  // Shared definitions keyed by stable ID; products list the IDs and the matching display labels in the same order.
  specifications?: Record<string, { label: string; type: string; unit?: string; values?: string[] }>;
  categories: { id?: string; name: string; image?: string; color?: { background: string; ink: string }; products: {
    id?: string; name: string; aliases: string[]; image?: string; parts: string[]; specifications: string[];
    specificationIds?: string[]; keySpecifications?: string[]; recurringService: boolean; typicalService?: string;
  }[] }[];
};

type Values = Record<string, string>;
type Report = { label: string; value: string };
export type LibraryMutation = {
  action: string; assetId?: string; expectedVersion?: number; fields: Record<string, unknown>;
  title: string; subject: string; report: Report[];
};
type Profile = {
  product: string; nickname: string | null; brand: string | null; model: string | null; color: string | null;
  location: string | null; serialNumber: string | null; purchasedOn: string | null; purchasePrice: number | null;
  purchaseCurrency: string | null; purchaseSource: string | null; recurringService: boolean; notes: string | null; specifications: Record<string, string>;
  version: number; deletedAt: string | null; legacyLabel: string | null;
};
type Part = {
  id: string; name: string; position: string | null; brand: string | null; model: string | null;
  installedOn: string | null; removedOn: string | null; predecessorId: string | null; version: number;
  specifications: Record<string, string>; purchasePrice: number | null; purchaseCurrency: string | null;
  // True when a warranty or a service record refers to the part, so it cannot be deleted yet.
  inUse?: boolean;
};
type Coverage = {
  id: string; label: string; partId: string | null; startsOn: string | null; expiresOn: string;
  provider: string | null; terms: string | null; extended?: boolean; price?: number | null; priceCurrency?: string | null;
};
type Visit = {
  id: string; completedOn: string; nextOn: string | null; description: string | null; generalService: boolean;
  provider: string | null; totalCost: number | null; costCurrency: string | null;
  actions: { partId: string; action: string; successorId: string | null; charge: number | null; chargeCurrency: string | null }[];
};
export type LibraryDetail = { profile: Profile; parts: Part[]; coverages: Coverage[]; maintenance: Visit[] };

// The order the product form and the saved details use.
const productFields = [
  ['nickname', 'Nickname'], ['brand', 'Brand'], ['model', 'Model'], ['purchasedOn', 'Purchase date', 'date'],
  ['purchaseSource', 'Purchase source'], ['purchasePrice', 'Purchase price'], ['purchaseCurrency', 'Currency'],
  ['color', 'Color'], ['location', 'Where you keep it'], ['serialNumber', 'Serial number'], ['notes', 'Notes'],
];
const partFields = [
  ['name', 'Part name'], ['brand', 'Part brand'], ['model', 'Part model or number'],
  ['purchasePrice', 'Part purchase price'], ['purchaseCurrency', 'Part currency code'],
  ['installedOn', 'Installation date', 'date'], ['specifications', 'Part specifications'],
];
const coverageFields = [
  ['provider', 'Provider'], ['startsOn', 'Coverage start', 'date'], ['expiresOn', 'Coverage expiry', 'date'],
  ['price', 'Warranty price'], ['priceCurrency', 'Warranty currency'], ['terms', 'Terms'],
];
const visitFields = [
  ['completedOn', 'Visit date', 'date'], ['provider', 'Service source'], ['totalCost', 'Total visit cost'],
  ['costCurrency', 'Cost currency code'], ['description', 'Visit notes'],
];

function initial(values: object, fields: string[][]): Values {
  const source = values as Record<string, unknown>;
  return Object.fromEntries(fields.map(([key]) => [key, key === 'specifications'
    ? Object.entries((source[key] as Record<string, string> | undefined) ?? {}).map(([k, v]) => k + ': ' + v).join('\n')
    : String(source[key] ?? '')]));
}

function payload(values: Values): Record<string, unknown> {
  const fields: Record<string, unknown> = { ...values };
  // An amount without a chosen currency is in rupees; no amount means no currency.
  for (const [amount, currency] of Object.entries(CURRENCY_OF)) {
    if (amount in values || currency in values) fields[currency] = values[amount]?.trim() ? values[currency] || 'INR' : '';
  }
  if ('specifications' in values) {
    const specifications: Record<string, string> = Object.create(null);
    for (const line of values.specifications.split('\n').filter(line => line.trim())) {
      const colon = line.indexOf(':');
      if (colon < 1 || !line.slice(colon + 1).trim()) throw new Error('Enter specifications as Name: value, one per line.');
      const key = line.slice(0, colon).trim();
      if (!key || key in specifications) throw new Error('Use a distinct name for each specification.');
      specifications[key] = line.slice(colon + 1).trim();
    }
    fields.specifications = specifications;
  }
  return fields;
}

// A price and its currency are one entry: one input group in forms and one row ("₹8,999") in details.
const CURRENCY_OF: Record<string, string> = { purchasePrice: 'purchaseCurrency', totalCost: 'costCurrency', charge: 'chargeCurrency', price: 'priceCurrency' };
const CURRENCY_KEYS = new Set(Object.values(CURRENCY_OF));
function money(amount: string, currency: string) {
  try {
    const whole = Number.isInteger(Number(amount));
    return new Intl.NumberFormat('en-IN', { style: 'currency', currency: currency || 'INR', minimumFractionDigits: whole ? 0 : 2, maximumFractionDigits: 2 }).format(Number(amount));
  } catch { return [amount, currency].filter(Boolean).join(' '); }
}

function report(values: Values, labels: string[][]): Report[] {
  return labels.filter(([key]) => values[key]?.trim() && !CURRENCY_KEYS.has(key)).map(([key, label, type]) =>
    ({ label, value: type === 'date' ? displayDate(values[key]) : CURRENCY_OF[key] ? money(values[key], values[CURRENCY_OF[key]]) : values[key] }));
}

/** The currency beside an amount: the styled dropdown of common codes, or another three-letter code. */
function CurrencyInput({ id, value, set, label = 'Currency' }: { id: string; value: string; set: (code: string) => void; required?: boolean; label?: string }) {
  const codes = ['INR', 'USD', 'EUR', 'GBP', 'AED', 'CAD', 'AUD', 'JPY', 'SGD'];
  const [custom, setCustom] = useState(Boolean(value && !codes.includes(value)));
  useEffect(() => { if (value && !codes.includes(value)) setCustom(true); }, [value]);
  const symbol = (code: string) => code === 'AED' ? 'د.إ' : new Intl.NumberFormat('en', { style: 'currency', currency: code, currencyDisplay: 'narrowSymbol' })
    .formatToParts(1).find(part => part.type === 'currency')?.value;
  const options = codes.map(code => code + ' · ' + symbol(code));
  return <Combo id={id} label={label} hideLabel options={options}
    value={custom ? value : options[Math.max(0, codes.indexOf(value || 'INR'))]}
    otherText={{ option: 'Other currency', chosen: 'Other', input: 'Other currency code' }}
    set={next => {
      const listed = options.indexOf(next);
      setCustom(listed < 0);
      set(listed >= 0 ? codes[listed] : next.toUpperCase().replace(/[^A-Z]/g, '').slice(0, 3));
    }} />;
}

const today = () => new Date().toLocaleDateString('en-CA');

function Inputs({ labels, values, set, required = [], suggestions }: {
  labels: string[][]; values: Values; set: (key: string, value: string) => void; required?: string[]; suggestions?: string[];
}) {
  const root = useId();
  return <>{labels.map(([key, label, type]) => {
    const id = root + key;
    const multiline = ['specifications', 'notes', 'terms', 'description'].includes(key);
    if (key === 'name' && suggestions?.length) return <Combo key={key} id={id} label={label} value={values[key] || ''}
      options={suggestions} required={required.includes(key)} set={value => set(key, value)} />;
    if (CURRENCY_KEYS.has(key)) return null;
    if (key === 'specifications') return <TextSpecRows key={key} value={values[key] ?? ''} set={value => set(key, value)} />;
    const currencyKey = CURRENCY_OF[key];
    if (currencyKey) return <div key={key} className="field">
      <label htmlFor={id}>{label}{required.includes(key) && <span aria-hidden="true"> *</span>}</label>
      <div className="money">
        <CurrencyInput id={id + 'currency'} value={values[currencyKey] ?? ''} required={false} set={value => set(currencyKey, value)}
          label={labels.find(([name]) => name === currencyKey)?.[1] ?? 'Currency'} />
        <input id={id} type="number" min={0} step="0.01" inputMode="decimal" value={values[key] ?? ''} required={required.includes(key)}
          onChange={event => set(key, event.target.value)} />
      </div>
    </div>;
    return <div key={key} className={multiline ? 'field wide' : 'field'}>
      <label htmlFor={id}>{label}{required.includes(key) && <span aria-hidden="true"> *</span>}</label>
      {multiline ? <textarea id={id} rows={2} value={values[key] ?? ''} maxLength={key === 'specifications' ? 8000 : 2000}
        placeholder={key === 'specifications' ? 'Size: 90/100-10' : undefined}
        onChange={event => set(key, event.target.value)} /> :
        <input id={id} type={type ?? 'text'}
          max={['purchasedOn', 'completedOn', 'installedOn'].includes(key) ? today() : undefined} value={values[key] ?? ''} required={required.includes(key)}
          maxLength={160} onChange={event => set(key, event.target.value)} />}
    </div>;
  })}</>;
}

function matchingProducts(catalog: Catalog | undefined, value: string) {
  const key = value.trim().toLowerCase();
  return (catalog?.categories ?? []).flatMap(category => category.products
    .filter(product => [product.name, ...product.aliases].some(name => name.toLowerCase() === key))
    .map(product => ({ ...product, category: category.name })));
}

type SpecRow = { key: number; name: string; value: string; other?: boolean };
let specKey = 0;
const specRow = (name: string, value = '', other = false): SpecRow => ({ key: ++specKey, name, value, other });
const specRecord = (rows: SpecRow[]) => Object.fromEntries(rows.filter(row => row.name.trim() && row.value.trim())
  .map(row => [row.name.trim(), row.value.trim()]));
function mergeSpecs(rows: SpecRow[], values: Record<string, string>) {
  const next = rows.map(row => ({ ...row }));
  for (const [name, value] of Object.entries(values)) {
    const row = next.find(item => item.name.toLowerCase() === name.toLowerCase());
    if (row) row.value = value; else next.push(specRow(name, value));
  }
  return next;
}

/** Specifications as rows: pick a name from the product's list (or type another) and enter its value. */
function SpecRows({ rows, setRows, names, hint, maxLength }: {
  rows: SpecRow[]; setRows: (rows: SpecRow[]) => void; names: string[]; hint: (name: string) => string | undefined; maxLength: number;
}) {
  const update = (key: number, changes: Partial<SpecRow>) => setRows(rows.map(row => row.key === key ? { ...row, ...changes } : row));
  return <fieldset className="spec-rows wide">
    <legend>Specifications (optional)</legend>
    {rows.map(row => {
      const free = names.filter(name => name === row.name || !rows.some(item => item.name === name));
      return <div className="spec-row" key={row.key}>
        {names.length ? <Combo id={'spec' + row.key} label="Specification name" hideLabel value={row.name} options={free}
          set={name => update(row.key, { name })} placeholder="Choose…" /> :
          <input aria-label="Specification name" placeholder="Name" maxLength={80} value={row.name}
            onChange={event => update(row.key, { name: event.target.value })} />}
        <input aria-label={row.name || 'Specification value'} placeholder={hint(row.name) ?? 'Value'} maxLength={maxLength} value={row.value}
          onChange={event => update(row.key, { value: event.target.value })} />
        <button type="button" className="icon-button" aria-label={'Remove ' + (row.name || 'specification')}
          onClick={() => setRows(rows.filter(item => item.key !== row.key))}>×</button>
      </div>;
    })}
    <button type="button" className="secondary small" onClick={() => setRows([...rows, specRow('')])}>+ Add specification</button>
  </fieldset>;
}

export function ProductForm({ catalog, existing, draftSeed, review, cancel, answerRef: suppliedAnswerRef }: {
  catalog?: Catalog; existing?: { asset: Pick<Asset, 'id' | 'name' | 'category' | 'hasImage' | 'version'>; profile: Profile };
  answerRef?: { current: ((text: string, correction: boolean) => Promise<string>) | undefined }; draftSeed?: Values; review: (draft: LibraryMutation) => void; cancel: () => void;
}) {
  const workspace = useContext(ActionWorkspace);
  const answerRef = suppliedAnswerRef ?? workspace.answerRef;
  const form = useRef<HTMLFormElement>(null);
  const [product, setProduct] = useState(existing?.profile.product ?? draftSeed?.product ?? '');
  const [category, setCategory] = useState(existing?.asset.category ?? draftSeed?.category ?? '');
  const [values, setValues] = useState<Values>(() => {
    const fields = initial(existing?.profile ?? draftSeed ?? {}, productFields);
    return { ...fields, purchaseCurrency: fields.purchaseCurrency || 'INR' };
  });
  const [recurrence, setRecurrence] = useState(existing ? String(existing.profile.recurringService) : '');
  const [error, setError] = useState('');
  const [imageData, setImageData] = useState<string | null>();
  const [imageBusy, setImageBusy] = useState(false);
  const id = useId();
  const matches = matchingProducts(catalog, product);
  const typicalRecurring = matches[0]?.recurringService ?? false;
  useEffect(() => {
    if (matches.length === 1 && !category) setCategory(matches[0].category);
  }, [catalog, product]);
  const inferred = matches[0]?.category ?? 'Other / Custom';
  const legacy = existing?.profile.legacyLabel;
  const categoryNames = (catalog?.categories ?? []).map(item => item.name);
  const inCategory = catalog?.categories.find(group => group.name === category);
  const productNames = (inCategory ? [inCategory] : catalog?.categories ?? []).flatMap(group => group.products.map(item => item.name));

  const [version] = useState(existing?.profile.version);
  const [peers, setPeers] = useState<Asset[]>([]);
  const title = matches.length === 1 ? matches[0].name : product.trim();
  useEffect(() => {
    const request = new AbortController();
    setPeers([]);
    if (title) api<{items: Asset[]}>('/assets?q=' + encodeURIComponent(title), undefined, request.signal)
      .then(result => { if (!request.signal.aborted) setPeers(result.items.filter(asset =>
        asset.id !== existing?.asset.id && asset.product?.toLowerCase() === title.toLowerCase())); }).catch(() => {});
    return () => request.abort();
  }, [title, existing?.asset.id]);
  const required = [...(catalog?.requiredProfileFields ?? ['brand', 'purchaseSource', 'purchasePrice', 'purchaseCurrency']), ...(peers.length ? ['nickname'] : [])]
    .filter(key => key !== 'purchaseCurrency'); // the currency is part of the price entry and defaults to rupees
  const specNames = matches.length === 1 ? matches[0].specifications : [];
  // Voice asks about a few key specifications; the form lets you add any specification for the product.
  const keySpecs = matches.length === 1 ? matches[0].keySpecifications ?? specNames : [];
  const specHint = (name: string) => {
    const definition = catalog?.specifications?.[matches[0]?.specificationIds?.[specNames.indexOf(name)] ?? ''];
    return definition?.unit ?? (definition?.type === 'boolean' ? 'Yes / No' : definition?.values?.slice(0, 4).join(' / '));
  };
  const [specs, setSpecs] = useState<SpecRow[]>(() => Object.entries(existing?.profile.specifications ?? {}).map(([name, value]) => specRow(name, value)));
  // Choosing a product offers its key specifications as empty rows and drops ones that belong to other products.
  useEffect(() => {
    if (matches.length !== 1) return;
    const known = new Set(Object.values(catalog?.specifications ?? {}).map(item => item.label));
    setSpecs(current => {
      const kept = current.filter(row => row.value.trim() && (row.other || specNames.includes(row.name) || !known.has(row.name)));
      return [...kept, ...keySpecs.filter(name => !kept.some(row => row.name === name)).map(name => specRow(name))];
    });
  }, [catalog, title]);
  const [consent, setConsent] = useState('');
  const lastQuestion = useRef('');
  const beforeAnswer = useRef<{ product: string; category: string; values: Values; specs: SpecRow[]; consent: string; question: string } | undefined>(undefined);
  function prompt(current: Values, choice: string, record: Record<string, string>, named = title) {
    if (!named) return 'Which product is it?';
    const missingFields = required.filter(key => !current[key]?.trim());
    if (missingFields.length) return 'Please tell me ' + missingFields.map(key => ({
      brand: 'the brand', purchaseSource: 'where you purchased it', purchasePrice: 'the price',
      purchaseCurrency: 'the currency', nickname: 'a distinct nickname',
    }[key] ?? key)).join(', ') + '.';
    // Only ask about specifications that are still empty.
    const remaining = keySpecs.filter(name => !record[name]);
    if (remaining.length && !choice) return remaining.length === keySpecs.length
      ? 'Would you like to add detailed specifications such as ' + remaining.join(', ') + '?'
      : 'Would you also like to add ' + remaining.join(', ') + '?';
    if (choice === 'yes' && remaining.length) return 'What is the ' + remaining[0] + '?';
    return 'Say save, or tap Save, when you are ready. You can add specifications or change other details anytime.';
  }
  useEffect(() => {
    if (!answerRef) return;
    answerRef.current = async (text, correction) => {
      // "Save" or "save it" submits the form, like tapping Save.
      if (/^(?:(?:yes|ok|okay|please|now|and)[,. ]+)*save(?: (?:it|this|that|the (?:product|asset)|now|please))*[.! ]*$/i.test(text.trim())) {
        if (form.current?.reportValidity()) { form.current.requestSubmit(); return 'Saving.'; }
        return prompt(values, consent, specRecord(specs));
      }
      const previous = correction && beforeAnswer.current ? beforeAnswer.current
        : { product, category, values, specs, consent, question: lastQuestion.current || prompt(values, consent, specRecord(specs)) };
      beforeAnswer.current = previous;
      const before = specRecord(previous.specs);
      const result = await api<Record<string, unknown>>('/profile-interpretations', {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ text, question: previous.question, values: { product: previous.product, ...previous.values, specifications: before },
          specifications: keySpecs, timeZone: Intl.DateTimeFormat().resolvedOptions().timeZone || 'UTC' }),
      });
      const updated = { ...previous.values };
      for (const key of ['brand', 'purchaseSource', 'purchasePrice', 'purchaseCurrency', 'color', 'nickname', 'model', 'location', 'purchasedOn']) {
        if (typeof result[key] === 'string') updated[key] = result[key] as string;
      }
      if (updated.purchasePrice) {
        updated.purchasePrice = updated.purchasePrice.replaceAll(',', '');
        if (!/^\d+(?:\.\d{1,2})?$/.test(updated.purchasePrice)) {
          updated.purchasePrice = previous.values.purchasePrice;
        }
      }
      // A product named in the answer ("I purchased the air fryer…") sets the product and its category.
      const named = typeof result.product === 'string' && !existing ? result.product : previous.product; // a saved asset keeps its product
      setProduct(named);
      setCategory(typeof result.product === 'string' && typeof result.category === 'string' && !existing ? result.category : previous.category);
      const choice = named !== previous.product ? '' : result.specificationConsent === 'yes' || result.specificationConsent === 'no'
        ? result.specificationConsent : previous.consent;
      const rows = mergeSpecs(previous.specs, result.specifications as Record<string, string> ?? {});
      const after = specRecord(rows);
      setValues(updated); setConsent(choice); setSpecs(rows);
      const changed = [...(named !== previous.product ? ['product'] : []),
        ...Object.keys(updated).filter(key => updated[key] !== previous.values[key]),
        ...Object.keys(after).filter(key => after[key] !== before[key])];
      const labels: Record<string, string> = {model: 'model', purchaseSource: 'purchase source', purchasePrice: 'price', purchasedOn: 'purchase date'};
      const feedback = changed.length ? 'Updated ' + changed.map(key => labels[key] ?? key).join(', ') + '. '
        : choice !== previous.consent ? '' : 'I could not identify a change from that answer. You can edit the form. ';
      const next = feedback + (named !== previous.product ? 'Please tell me the remaining details.'
        : prompt(updated, choice, after, named));
      lastQuestion.current = next;
      return next;
    };
    return () => { answerRef.current = undefined; };
  });
  function chooseProduct(value: string) {
    setProduct(value);
    const match = matchingProducts(catalog, value);
    if (match.length === 1) setCategory(match[0].category);
    setRecurrence('');
    setConsent('');
  }
  function chooseCategory(value: string) {
    setCategory(value);
    // Keep the product only when it belongs to the chosen category.
    if (categoryNames.includes(value) && matches.length === 1 && matches[0].category !== value) setProduct('');
  }
  function submit(event: FormEvent) {
    event.preventDefault();
    setError('');
    if (!title) { setError('Choose a product.'); return; }
    if (matches.length > 1) { setError('Choose which product you mean.'); return; }
    const named = specs.filter(row => row.name.trim() && row.value.trim()).map(row => row.name.trim().toLowerCase());
    if (new Set(named).size !== named.length) { setError('Use each specification name once.'); return; }
    if (specs.some(row => row.value.trim() && !row.name.trim())) { setError('Choose a name for each specification.'); return; }
    review({ action: existing ? 'edit_asset' : 'add_asset', assetId: existing?.asset.id, expectedVersion: version,
      fields: { ...values, purchaseCurrency: values.purchaseCurrency || 'INR', product: title, category: category || inferred, specifications: specRecord(specs),
        ...(imageData !== undefined ? { imageData } : {}), ...(recurrence ? { recurringService: recurrence === 'true' } : {}) },
      subject: title, title: existing ? 'Save asset changes' : 'Save new product', report: [] });
  }
  const set = (key: string, value: string) => setValues({ ...values, [key]: value });
  const fields = (keys: string[]) => productFields.filter(([key]) => keys.includes(key));

  return <form ref={form} onSubmit={submit} className="product-form">
    <h2>{existing ? 'Edit asset' : 'Add a product'}</h2>
    {legacy && <p className="hint">Previous label: {legacy}</p>}
    <div className="form-grid">
      <Combo id={id + 'category'} label="Category" value={category} options={[...new Set([...categoryNames, ...(category ? [category] : [])])]}
        set={chooseCategory} placeholder="Choose a category" allowOther={false} disabled={Boolean(existing)} />
      <Combo id={id} label="Product" required value={product} options={productNames} set={chooseProduct} placeholder="Choose a product" disabled={Boolean(existing)} />
      {matches.length > 1 && <div className="field wide actions" aria-label="Choose a product">
        <span className="hint">Which one do you mean?</span>
        {matches.map(item => <button type="button" className="secondary small" key={item.name}
          onClick={() => chooseProduct(item.name)}>{item.name}</button>)}
      </div>}
      <Inputs labels={fields(['nickname', 'brand', 'model', 'purchasedOn', 'purchaseSource', 'purchasePrice', 'purchaseCurrency'])} required={required} values={values} set={set} />
      <Inputs labels={fields(['color', 'location', 'serialNumber'])} required={required} values={values} set={set} />
      <div className="field"><label className="check"><input type="checkbox" checked={recurrence ? recurrence === 'true' : typicalRecurring}
        onChange={event => setRecurrence(String(event.target.checked))} /> Requires recurring service</label></div>
      <SpecRows rows={specs} setRows={setSpecs} names={specNames} hint={specHint} maxLength={catalog?.specificationValueSchema?.maxLength ?? 240} />
      <Inputs labels={fields(['notes'])} values={values} set={set} />
      <div className="field wide"><ProductImageInput id={existing?.asset.id} hasImage={existing?.asset.hasImage} version={existing?.profile.version}
        product={title || 'Product'} category={category || inferred} catalog={catalog} value={imageData}
        change={setImageData} loading={setImageBusy} /></div>
    </div>
    {error && <p role="alert">{error}</p>}
    <div className="actions"><button disabled={imageBusy}>Save</button>
      <button type="button" className="secondary" onClick={cancel}>Cancel</button></div>
  </form>;
}

const partChargeFields = [['charge', 'Part work charge'], ['chargeCurrency', 'Part work currency code']];

type Work = { key: number; partId: string; action: string; replacement: Values; newPart: Values; charge: string; chargeCurrency: string };

function RecordForm({ type, assetId, label, library, part, suggestions, review, cancel, extendedDefault }: {
  type: 'part' | 'coverage' | 'visit'; assetId: string; label: string; library: LibraryDetail; part?: Part;
  suggestions: string[]; review: (draft: LibraryMutation) => void; cancel: () => void; extendedDefault?: boolean;
}) {
  const labels = type === 'part' ? partFields : type === 'coverage' ? coverageFields : visitFields;
  const [values, setValues] = useState(() => initial(part ?? {}, labels));
  // Warranty target: the whole product, a saved part, or the name of a new part typed beside the dropdown.
  const WHOLE = 'Whole product';
  const [covers, setCovers] = useState(WHOLE);
  const targets = new Map<string, string>();
  for (const item of library.parts) {
    const caption = partCaption(item) + (item.removedOn ? ' · Former' : '');
    let unique = caption;
    for (let copy = 2; targets.has(unique); copy++) unique = caption + ' (' + copy + ')';
    targets.set(unique, item.id);
  }
  const [general, setGeneral] = useState(true);
  // A warranty bought separately (an extended warranty) has a price; the one that came with the product does not.
  const [extended, setExtended] = useState(Boolean(extendedDefault));
  const [nextOn, setNextOn] = useState('');
  const [work, setWork] = useState<Work[]>([]);
  const [counter, setCounter] = useState(0);
  const [error, setError] = useState('');
  const id = useId();
  const date = values.completedOn;
  const eligible = library.parts.filter(item => !item.removedOn || (date && date <= item.removedOn));

  function update(key: number, changes: Partial<Work>) {
    setWork(work.map(item => item.key === key ? { ...item, ...changes } : item));
  }

  function submit(event: FormEvent) {
    event.preventDefault();
    setError('');
    try {
      const fields = payload(values);
      let action = part ? 'edit_part' : 'add_part';
      if (part) fields.partId = part.id;
      if (type === 'part' && !values.name?.trim()) throw new Error('Choose or type the part name.');
      if (type === 'coverage') {
        action = 'add_coverage';
        fields.extended = extended;
        if (!extended || !values.price?.trim()) { delete fields.price; delete fields.priceCurrency; }
        if (covers === WHOLE) fields.partId = null;
        else if (targets.has(covers)) fields.partId = targets.get(covers);
        else if (covers.trim()) fields.newPart = { name: covers.trim() };
        else throw new Error('Type the new part’s name.');
      }
      if (type === 'visit') {
        action = 'record_maintenance';
        fields.generalService = general;
        fields.nextOn = general ? nextOn : '';
        fields.actions = work.map(item => ({
          ...(item.partId === 'other' ? { newPart: payload(item.newPart) } : { partId: item.partId }),
          action: item.action, charge: item.charge, chargeCurrency: item.charge ? item.chargeCurrency || 'INR' : '',
          ...(item.action === 'replaced' ? { replacement: payload(item.replacement) } : {}),
        }));
      }
      review({ action, assetId, expectedVersion: part?.version, fields, title: 'Save', subject: label, report: [] });
    } catch (failure) {
      setError((failure as Error).message);
    }
  }

  return <form onSubmit={submit}>
    <h3>{type === 'part' ? (part ? 'Edit part' : 'Add part') : type === 'coverage' ? 'Add warranty' : 'Record service visit'}</h3>
    <div className="form-grid">
      {type === 'coverage' && <Combo id={id} label="Covers" value={covers} options={[WHOLE, ...targets.keys()]} set={setCovers}
        otherText={{ option: '+ Add a new part…', chosen: 'New part', input: 'New part name' }} />}
      {type === 'coverage' && <div className="field"><label className="check"><input type="checkbox" checked={extended}
        onChange={event => setExtended(event.target.checked)} /> Extended or separately purchased warranty</label></div>}
      <Inputs labels={type === 'coverage' && !extended ? labels.filter(([key]) => key !== 'price' && key !== 'priceCurrency') : labels} values={values} set={(key, value) => setValues({ ...values, [key]: value })}
        required={type === 'part' ? ['name'] : type === 'coverage' ? ['expiresOn'] : ['completedOn']}
        suggestions={type === 'part' ? suggestions : undefined} />
      {type === 'visit' && <>
        <div className="field"><label className="check"><input type="checkbox" checked={general} onChange={event => setGeneral(event.target.checked)} /> General service performed</label></div>
        {general && <div className="field">
          <label htmlFor={id + 'next'}>Next general service date</label>
          <input id={id + 'next'} type="date" min={values.completedOn} value={nextOn} onChange={event => setNextOn(event.target.value)} />
        </div>}
      </>}
    </div>
    {type === 'visit' && <>
      {work.map((item, index) => <fieldset key={item.key}>
        <legend>Part work {index + 1}</legend>
        <div className="form-grid">
          <div className="field">
            <label htmlFor={id + 'part' + item.key}>Installed or historical part</label>
            <select id={id + 'part' + item.key} required value={item.partId} onChange={event => update(item.key, { partId: event.target.value })}>
              <option value="">Choose a saved part</option>
              {eligible.map(part => <option key={part.id} value={part.id}>{partCaption(part)}{part.removedOn ? ' · Former' : ''}</option>)}
              <option value="other">+ Add a new part…</option>
            </select>
          </div>
          <div className="field">
            <label htmlFor={id + 'action' + item.key}>Action</label>
            <select id={id + 'action' + item.key} value={item.action} onChange={event => update(item.key, { action: event.target.value })}>
              {['inspected', 'cleaned', 'repaired', 'replaced'].map(action => <option key={action}>{action}</option>)}
            </select>
          </div>
        </div>
        {item.partId === 'other' && <fieldset>
          <legend>Part worked on</legend>
          <div className="form-grid"><Inputs labels={partFields} values={item.newPart} required={['name']} suggestions={suggestions}
            set={(key, value) => update(item.key, { newPart: { ...item.newPart, [key]: value } })} /></div>
        </fieldset>}
        {item.action === 'replaced' && <fieldset><legend>Replacement part</legend>
          <div className="form-grid"><Inputs labels={partFields.filter(([key]) => key !== 'installedOn')}
            values={item.replacement} suggestions={suggestions} required={['name']}
            set={(key, value) => update(item.key, { replacement: { ...item.replacement, [key]: value } })} /></div></fieldset>}
        <div className="form-grid"><Inputs labels={partChargeFields} values={{ charge: item.charge, chargeCurrency: item.chargeCurrency }}
          set={(key, value) => update(item.key, { [key]: value })} /></div>
        <button type="button" className="secondary small" onClick={() => setWork(work.filter(row => row.key !== item.key))}>Remove part work</button>
      </fieldset>)}
      <button type="button" className="secondary small" onClick={() => {
        setWork([...work, { key: counter, partId: '', action: 'inspected', replacement: {}, newPart: {}, charge: '', chargeCurrency: '' }]);
        setCounter(counter + 1);
      }}>+ Add part work</button>
    </>}
    {error && <p role="alert">{error}</p>}
    <div className="actions"><button disabled={type === 'visit' && !general && !work.length}>Save {type === 'part' ? 'part' : type === 'coverage' ? 'warranty' : 'visit'}</button>
      <button type="button" className="secondary" onClick={cancel}>Cancel</button></div>
  </form>;
}

function partCaption(part: Part) {
  return [part.name, part.brand, part.model, part.installedOn && displayDate(part.installedOn)].filter(Boolean).join(' · ');
}

/** A warranty date, said as expired once it has passed. */
export function expiryText(date: string) {
  return date < new Date().toLocaleDateString('en-CA') ? 'Warranty expired on ' + displayDate(date) : displayDate(date);
}

function DefinitionList({ rows, titleCase }: { rows: Report[]; titleCase?: boolean }) {
  const visible = rows.filter(row => row.value);
  return visible.length > 0 && <dl className={titleCase ? 'title-case' : undefined}>{visible.map((row, index) => <div key={row.label + index}>
    <dt>{row.label}</dt><dd>{row.value}</dd>
  </div>)}</dl>;
}

/** A part's specifications: free name and value rows, kept in the form as "Name: value" lines. */
function TextSpecRows({ value, set }: { value: string; set: (value: string) => void }) {
  const [rows, setRows] = useState<SpecRow[]>(() => value.split('\n').filter(line => line.includes(':')).map(line => {
    const colon = line.indexOf(':');
    return specRow(line.slice(0, colon).trim(), line.slice(colon + 1).trim());
  }));
  return <SpecRows rows={rows} names={[]} hint={() => undefined} maxLength={160} setRows={next => {
    setRows(next);
    set(next.filter(row => row.name.trim() && row.value.trim()).map(row => row.name.trim().replaceAll(':', ' ') + ': ' + row.value.trim()).join('\n'));
  }} />;
}

/** Delete with a second tap to confirm. When blocked, the button looks disabled and explains why. */
function DeleteButton({ label, blocked, remove }: { label: string; blocked?: string; remove: () => void }) {
  const [armed, setArmed] = useState(false);
  const [shown, setShown] = useState(false);
  if (blocked) return <span className={'blocked-action' + (shown ? ' show-tip' : '')} data-tip={blocked}>
    <button type="button" className="secondary small danger-text" aria-disabled="true" title={blocked}
      onClick={() => setShown(!shown)} onBlur={() => setShown(false)}>{label}</button>
  </span>;
  return <button type="button" className={armed ? 'danger small' : 'secondary small danger-text'} onBlur={() => setArmed(false)}
    onClick={() => { if (armed) remove(); else setArmed(true); }}>{armed ? 'Confirm delete' : label}</button>;
}

export function LibrarySections({ asset, library, catalog, review, summary, editSignal = 0, coverageSignal = 0 }: {
  asset: Pick<Asset, 'id' | 'name' | 'category' | 'displayName'>;
  summary?: ReactNode; library: LibraryDetail; catalog?: Catalog; review: (draft: LibraryMutation) => void;
  /** Increases when "Edit asset" beside the asset's name is pressed. */
  editSignal?: number;
  /** Increases when "Add extended warranty" beside the asset's name is pressed. */
  coverageSignal?: number;
}) {
  const [section, setSection] = useState('Overview');
  const [editor, setEditor] = useState<{ type: 'asset' | 'part' | 'coverage' | 'visit'; part?: Part; extended?: boolean }>();
  const { profile, parts, coverages, maintenance } = library;
  useEffect(() => { if (editSignal > 0) setEditor({ type: 'asset' }); }, [editSignal]);
  useEffect(() => { if (coverageSignal > 0) { setSection('Warranties'); setEditor({ type: 'coverage', extended: true }); } }, [coverageSignal]);
  const latest = (dates: (string | null | undefined)[]) => dates.filter(Boolean).sort().at(-1) as string | undefined;
  // Parts have no schedule of their own: a recurring product's next general service covers them.
  const nextService = profile.recurringService ? maintenance.filter(visit => visit.nextOn)
    .sort((a, b) => a.completedOn.localeCompare(b.completedOn)).at(-1)?.nextOn : undefined;
  const label = asset.displayName ?? asset.name;
  const suggestions = matchingProducts(catalog, profile.product)[0]?.parts ?? [];
  const partLabel = (id: string) => {
    const part = parts.find(item => item.id === id);
    return part ? partCaption(part) : 'Part';
  };
  const visibility = (restore: boolean) => review({
    action: restore ? 'restore_asset' : 'delete_asset', assetId: asset.id, expectedVersion: profile.version, fields: {},
    title: restore ? 'Restore this asset?' : 'Delete this asset?', subject: label,
    report: [{ label: 'Effect', value: restore ? 'Return this asset and its history to the library.'
      : 'Hide this asset from search and voice recall. You can restore it with its history for 90 days; after that it is deleted permanently.' }],
  });
  const remove = (action: string, fields: Record<string, string>) => review({ action, assetId: asset.id, fields, title: 'Delete', subject: label, report: [] });
  if (profile.deletedAt) {
    // A deleted asset can be restored for 90 days from the day it was deleted.
    const day = (date: Date) => displayDate(date.toLocaleDateString('en-CA'));
    const deletedOn = new Date(profile.deletedAt);
    const removal = new Date(deletedOn.getTime() + 90 * 86400000);
    return <>
      {Number.isFinite(deletedOn.getTime()) && <p className="hint">Deleted on {day(deletedOn)}. It will be removed permanently on {day(removal)}.</p>}
      <button className="secondary" onClick={() => visibility(true)}>Restore asset</button>
    </>;
  }
  const specifications = Object.entries(profile.specifications ?? {});

  return <>
    <nav className="actions library-sections" aria-label="Asset sections">{['Overview', 'Parts', 'Warranties', 'History'].map(tab =>
      <button className="secondary" type="button" aria-pressed={section === tab} key={tab} onClick={() => {
        setSection(tab);
        setEditor(undefined);
      }}>{tab}</button>)}</nav>
    {section === 'Overview' && <>
      {summary}
      <div className="detail-columns">
        <DefinitionList rows={[
          ...report(initial(profile, productFields), productFields),
          { label: 'Service pattern', value: profile.recurringService ? 'Recurring maintenance' : 'Service as needed' },
          { label: 'Previous label', value: profile.legacyLabel ?? '' },
        ]} />
        {specifications.length > 0 && <DefinitionList rows={specifications.map(([name, value]) => ({ label: name, value }))} />}
      </div>
      <div className="actions">
        <button className="secondary danger-text" onClick={() => visibility(false)}>Delete asset</button>
      </div>
    </>}
    {section === 'Parts' && <>
      <button className="secondary" onClick={() => setEditor({ type: 'part' })}>+ Add part</button>
      {parts.length === 0 && <p className="hint">No parts added yet.</p>}
      {(['Installed parts', 'Former parts'] as const).map(group => {
        const listed = parts.filter(item => Boolean(item.removedOn) === (group === 'Former parts'));
        return listed.length > 0 && <section key={group}>
          <h3>{group}</h3>
          {listed.map(item => <article className="library-record" key={item.id}>
            <div className="record-head"><h4>{item.name}</h4>
              <div className="actions">
                <button className="secondary small" aria-label={'Edit ' + item.name} onClick={() => setEditor({ type: 'part', part: item })}>Edit</button>
                <DeleteButton label={'Delete ' + item.name} remove={() => remove('delete_part', { partId: item.id })}
                  blocked={item.inUse ? 'This part has a warranty or service history. Delete those records first.' : undefined} />
              </div></div>
            <div className="detail-columns">
              {/* One table: the part's own details first, then its warranty and service dates. */}
              <DefinitionList rows={[
                ...report(initial(item, partFields), partFields.filter(([key]) => key !== 'name' && key !== 'specifications')),
                { label: 'Removed', value: item.removedOn ? displayDate(item.removedOn) : '' },
                { label: 'Replaced', value: item.predecessorId ? partLabel(item.predecessorId) : '' },
                { label: 'Successor', value: (id => id ? partLabel(id) : '')(parts.find(next => next.predecessorId === item.id)?.id) },
                ...(item.removedOn ? [] : (() => {
                  const warranty = latest(coverages.filter(coverage => coverage.partId === item.id).map(coverage => coverage.expiresOn));
                  const service = latest(maintenance.filter(visit => visit.actions.some(action => action.partId === item.id || action.successorId === item.id))
                    .map(visit => visit.completedOn));
                  return [
                    { label: 'Warranty expiry', value: warranty ? expiryText(warranty) : 'No saved date' },
                    { label: 'Latest completed service', value: service ? displayDate(service) : 'No saved services' },
                    { label: 'Next service', value: profile.recurringService ? (nextService ? displayDate(nextService) : 'No saved date') : '' },
                  ];
                })()),
              ]} />
              {Object.keys(item.specifications ?? {}).length > 0 &&
                <DefinitionList titleCase rows={Object.entries(item.specifications).map(([name, value]) => ({ label: name, value }))} />}
            </div>
          </article>)}
        </section>;
      })}
    </>}
    {section === 'Warranties' && <>
      <button className="secondary" onClick={() => setEditor({ type: 'coverage' })}>+ Add warranty</button>
      {coverages.length === 0 && <p className="hint">No warranties saved yet.</p>}
      {coverages.map(coverage => <article className="library-record" key={coverage.id}>
        <div className="record-head"><h4>{coverage.partId ? parts.find(item => item.id === coverage.partId)?.name ?? 'Part' : 'Whole product'}</h4>
          <DeleteButton label="Delete warranty" remove={() => remove('delete_coverage', { coverageId: coverage.id })} /></div>
        <DefinitionList rows={[{ label: 'Type', value: coverage.extended ? 'Extended warranty' : '' },
          ...report(initial(coverage, coverageFields), coverageFields).map(row => row.label === 'Coverage expiry'
            ? { ...row, value: expiryText(coverage.expiresOn) } : row)]} />
      </article>)}
    </>}
    {section === 'History' && <>
      <button className="secondary" onClick={() => setEditor({ type: 'visit' })}>+ Record service visit</button>
      {maintenance.length === 0 && <p className="hint">No service visits recorded yet.</p>}
      {maintenance.map(visit => <article className="library-record" key={visit.id}>
        <div className="record-head"><h4>{displayDate(visit.completedOn)}</h4>
          <DeleteButton label="Delete visit" remove={() => remove('delete_maintenance', { visitId: visit.id })} /></div>
        <DefinitionList rows={[
          ...report(initial(visit, visitFields), visitFields.filter(([key]) => key !== 'completedOn')),
          { label: 'Service', value: visit.generalService ? 'General service' : '' },
          { label: 'Next general service', value: visit.nextOn ? displayDate(visit.nextOn) : '' },
          ...visit.actions.flatMap(action => [
            ...(action.successorId
              ? [{ label: 'Old part', value: partLabel(action.partId) }, { label: 'New part', value: partLabel(action.successorId) }]
              : [{ label: 'Part ' + action.action, value: partLabel(action.partId) }]),
            { label: 'Part work charge', value: action.charge != null ? money(String(action.charge), action.chargeCurrency ?? '') : '' },
          ]),
        ]} />
      </article>)}
    </>}
    {editor && <ActionForm cancel={() => setEditor(undefined)}>{editor.type === 'asset' ? <ProductForm catalog={catalog} existing={{ asset, profile }} review={review}
      cancel={() => setEditor(undefined)} /> : editor &&
      <RecordForm key={editor.type + editor.part?.id} type={editor.type} assetId={asset.id} label={label}
        library={library} part={editor.part} suggestions={suggestions} review={review} cancel={() => setEditor(undefined)}
        extendedDefault={editor.extended} />}</ActionForm>}
  </>;
}

/** Only deleting or restoring an asset still asks for confirmation; everything else saves directly. */
export function LibraryReview({ mutation, busy, save, cancel }: {
  mutation: LibraryMutation; busy: boolean; save: () => void; cancel: () => void;
}) {
  return <>
    <h2>{mutation.title}</h2>
    <p>{mutation.subject}</p>
    {typeof mutation.fields.imageData === 'string' && <ProductVisual product={mutation.subject} preview={mutation.fields.imageData} />}
    <DefinitionList rows={mutation.report} />
    <div className="actions">
      <button className={mutation.action === 'delete_asset' ? 'danger' : undefined} disabled={busy} onClick={save}>{busy ? 'Saving…' : mutation.action === 'delete_asset' ? 'Delete asset'
        : mutation.action === 'restore_asset' ? 'Confirm restoration' : 'Save'}</button>
      <button disabled={busy} className="secondary" onClick={cancel}>Cancel</button>
    </div>
  </>;
}
