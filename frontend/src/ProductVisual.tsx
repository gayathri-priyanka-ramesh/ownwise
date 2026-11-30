import { useEffect, useId, useRef, useState } from 'react';
import { api } from './api';
import type { Catalog } from './AssetLibrary';

export function ProductVisual({ id, product, category, catalog, hasImage, version, deleted, preview, removed }: {
  id?: string; product: string; category?: string | null; catalog?: Catalog; hasImage?: boolean;
  version?: number; deleted?: boolean; preview?: string; removed?: boolean;
}) {
  const catalogImage = catalog?.categories.flatMap(group => group.products).find(item =>
    [item.name, ...item.aliases].some(name => name.toLowerCase() === product.toLowerCase()))?.image;
  const localCatalogImage = catalogImage?.startsWith('/') && !catalogImage.startsWith('//') ? catalogImage : undefined;
  const upload = preview ?? (id && hasImage && !removed
    ? '/api/assets/' + id + '/image?v=' + (version ?? 0) + (deleted ? '&includeDeleted=true' : '') : undefined);
  // Order: the user's photo, the catalog picture for the product, then the generic picture (custom products).
  const sources = [upload, localCatalogImage, catalog?.fallbackImage].filter((value): value is string => Boolean(value));
  const [failed, setFailed] = useState(0);
  const signature = sources.join('|');
  useEffect(() => setFailed(0), [signature]);
  return <div className="product-visual">
    {sources[failed] ? <img src={sources[failed]} alt={product} onError={() => setFailed(value => value + 1)} /> :
      <div className="image-placeholder" role="img" aria-label={product + ' · no product image'}>
        <span className="placeholder-shape" aria-hidden="true">{product.slice(0, 1).toUpperCase()}</span>
        <span>{category || 'Household asset'}</span>
      </div>}
  </div>;
}

export function ProductImageInput({ id: assetId, hasImage, version, product, category, catalog, value, change, loading }: {
  id?: string; hasImage?: boolean; version?: number; product: string; category: string; catalog?: Catalog;
  value: string | null | undefined; change: (data: string | null) => void; loading: (busy: boolean) => void;
}) {
  const id = useId();
  const input = useRef<HTMLInputElement>(null);
  const request = useRef<AbortController | undefined>(undefined);
  const generation = useRef(0);
  const [error, setError] = useState('');
  const [busy, setBusy] = useState(false);
  useEffect(() => () => { generation.current++; request.current?.abort(); }, []);
  async function select(file?: File) {
    if (!file) return;
    const current = ++generation.current;
    request.current?.abort();
    setError('');
    if (!['image/jpeg', 'image/png', 'image/webp'].includes(file.type) || file.size > 5 * 1024 * 1024) {
      setError('Choose a JPEG, PNG or WebP image up to 5 MB.');
      return;
    }
    request.current = new AbortController();
    setBusy(true); loading(true);
    try {
      const body = new FormData(); body.append('image', file);
      const result = await api<{ dataUrl: string }>('/product-images', { method: 'POST', body }, request.current.signal);
      if (current === generation.current) change(result.dataUrl);
    } catch (failure) {
      if (current === generation.current) setError((failure as Error).message);
    } finally {
      if (current === generation.current) { setBusy(false); loading(false); }
    }
  }
  const present = typeof value === 'string' || (value === undefined && hasImage);
  return <fieldset className="image-input">
    <legend>Product image (optional)</legend>
    <ProductVisual id={assetId} hasImage={hasImage} version={version} product={product} category={category}
      catalog={catalog} preview={value ?? undefined} removed={value === null} />
    <label className="sr-only" htmlFor={id}>Product image (optional)</label>
    <input ref={input} id={id} type="file" tabIndex={-1} accept="image/jpeg,image/png,image/webp" disabled={busy}
      onChange={event => { void select(event.target.files?.[0]); event.target.value = ''; }} />
    <div className="actions">
      <button className="secondary" type="button" disabled={busy} onClick={() => input.current?.click()}>
        {present ? 'Replace photo' : 'Choose photo'}
      </button>
      {present && <button className="secondary" type="button" disabled={busy} onClick={() => { change(null); setError(''); }}>Remove photo</button>}
    </div>
    {busy && <p role="status">Preparing image…</p>}
    {error && <p role="alert">{error}</p>}
  </fieldset>;
}
