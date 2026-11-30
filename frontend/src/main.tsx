import { useCallback, useEffect, useRef, useState } from 'react';
import type { CSSProperties, ReactNode } from 'react';
import { createRoot } from 'react-dom/client';
import './style.css';

import { api, ApiError, displayDate } from './api';
import type { Asset, AssetPrice, Fields, ServiceEvent, ServiceFields, ServiceProposal, Warranty, WarrantyProposal } from './api';
import { VoiceEntry } from './VoiceEntry';
import { ActionWorkspace } from './ActionWorkspace';
import { ProductVisual } from './ProductVisual';
import { ServiceReview } from './ServiceReview';
import { LibraryReview, LibrarySections, ProductForm, expiryText } from './AssetLibrary';
import type { Catalog, LibraryDetail, LibraryMutation } from './AssetLibrary';

type AssetDraft = { action: 'add_asset'; requestId: string; fields: Fields; duplicates?: Asset[] };
type WarrantyDraft = Omit<WarrantyProposal, 'type'> & { requestId: string };
type ServiceDraft = Omit<ServiceProposal, 'type'> & { requestId: string };
type Draft = AssetDraft | WarrantyDraft | ServiceDraft | { action: 'library'; requestId: string; mutation: LibraryMutation };
type Detail = Asset & { warranty: Warranty | null; serviceHistory: ServiceEvent[]; library: LibraryDetail };
type Readiness = { storage: string; voice: string };

function AssetDetail({ id, close, reviewWarranty, reviewService, reviewLibrary, catalog, deleted, busy, refresh, voiceEdit, voiceEditOpened }: {
  id: string; close: () => void; reviewWarranty: (asset: Detail) => void; reviewService: (asset: Detail) => void; reviewLibrary: (mutation: LibraryMutation) => void;
  catalog?: Catalog; deleted: boolean; busy: boolean; refresh: number;
  /** Set when a spoken request asks to edit this asset; the edit form opens once the asset has loaded. */
  voiceEdit: boolean; voiceEditOpened: () => void;
}) {
  const [asset, setAsset] = useState<Detail>();
  const [error, setError] = useState('');
  const [editSignal, setEditSignal] = useState(0);
  const [coverageSignal, setCoverageSignal] = useState(0);
  useEffect(() => {
    if (!voiceEdit || asset?.id !== id) return;
    setEditSignal(value => value + 1);
    voiceEditOpened();
  }, [voiceEdit, asset?.id]);

  useEffect(() => {
    const request = new AbortController();
    const load = () => api<Detail>('/assets/' + id + (deleted ? '?includeDeleted=true' : ''), undefined, request.signal).then(value => { if (!request.signal.aborted) { setAsset(value); setError(''); } }).catch(error => {
      if (!request.signal.aborted) { setAsset(undefined); setError(error.message); }
    });
    void load();
    const timer = window.setInterval(load, 3500);
    return () => { request.abort(); window.clearInterval(timer); };
  }, [id, deleted, refresh]);

  // The product's warranty runs to the latest whole-product cover, which may be an extended warranty added later.
  const today = new Date().toLocaleDateString('en-CA');
  const productExpiry = [asset?.warranty?.expiresOn, ...(asset?.library.coverages ?? []).filter(cover => !cover.partId).map(cover => cover.expiresOn)]
    .filter(Boolean).sort().at(-1) as string | undefined;
  const expired = Boolean(productExpiry && productExpiry < today);

  return <section className="card detail" aria-label="Asset detail">
    <button className="secondary back-link" onClick={close}>← Back to library</button>
    {error && <p role="alert">{error}</p>}
    {!asset && !error && <p role="status">Loading asset…</p>}
    {asset && <>
      <div className="asset-heading" style={(() => { const theme = catalog?.categories.find(group => group.name === asset.category)?.color; return theme ? { '--theme-bg': theme.background, '--theme-ink': theme.ink } as CSSProperties : undefined; })()}>
        <ProductVisual id={asset.id} hasImage={asset.hasImage} product={asset.library.profile.product} category={asset.category}
          version={asset.library.profile.version} deleted={deleted} catalog={catalog} />
        <div><p className="eyebrow title-case">{asset.category}</p><h1 className="title-case">{asset.name}</h1>
          <p className="asset-identity">{asset.library.profile.nickname && <span className="nickname">{asset.library.profile.nickname}</span>}{[asset.library.profile.brand, asset.library.profile.model].filter(Boolean).join(' ')}</p>
          {!asset.library.profile.deletedAt && <div className="actions asset-quick-actions">
            {expired
              ? <button className="secondary small" disabled={busy} onClick={() => setCoverageSignal(coverageSignal + 1)}>Add extended warranty</button>
              : <button className="secondary small" disabled={busy} onClick={() => reviewWarranty(asset)}>Set warranty expiry</button>}
            <button className="secondary small" disabled={busy} onClick={() => reviewService(asset)}>Record completed service</button>
            <button className="secondary small" disabled={busy} onClick={() => setEditSignal(editSignal + 1)}>Edit asset</button>
          </div>}</div>
      </div>
      <LibrarySections asset={asset} library={asset.library} catalog={catalog} review={reviewLibrary} editSignal={editSignal} coverageSignal={coverageSignal}
        summary={<dl className="date-summary">
          <div><dt>Warranty expiry</dt><dd>{productExpiry ? expiryText(productExpiry) : 'No saved date'}</dd></div>
          <div><dt>Latest completed service</dt><dd>{asset.serviceHistory[0] ? displayDate(asset.serviceHistory[0].completedOn) : 'No saved services'}</dd></div>
          <div><dt>Next service</dt><dd>{asset.serviceHistory[0]?.nextOn ? displayDate(asset.serviceHistory[0].nextOn) : 'No saved date'}</dd></div>
        </dl>} />
    </>}
  </section>;
}

/** Placeholder account: the prototype has no sign-in, and says so when the profile is opened. */
function Profile() {
  const [open, setOpen] = useState(false);
  return <div className="profile">
    <button type="button" className="profile-button" aria-expanded={open} aria-describedby={open ? 'profile-note' : undefined}
      onClick={() => setOpen(!open)} onBlur={() => setOpen(false)}>
      <span className="avatar" aria-hidden="true">DU</span><span className="profile-name">Demo User</span>
    </button>
    {open && <p id="profile-note" role="status" className="profile-note">Sign-in is not handled in this prototype. Everyone shares this demo household.</p>}
  </div>;
}

/**
 * One category as a row of cards that scrolls sideways, with arrow buttons when there is more to see.
 * Its name opens the category's own page, where every item is shown in a grid.
 */
function Carousel({ title, count, children, expanded, toggle }: {
  title: string; count: number; children: ReactNode; expanded: boolean; toggle: () => void;
}) {
  const list = useRef<HTMLUListElement>(null);
  const [edges, setEdges] = useState({ start: false, end: false });
  useEffect(() => {
    const element = list.current;
    if (!element) return;
    const measure = () => setEdges({ start: element.scrollLeft > 4,
      end: element.scrollLeft + element.clientWidth < element.scrollWidth - 4 });
    measure();
    element.addEventListener('scroll', measure, { passive: true });
    window.addEventListener('resize', measure);
    return () => { element.removeEventListener('scroll', measure); window.removeEventListener('resize', measure); };
  }, [count, expanded]);
  const move = (direction: number) => list.current?.scrollBy({ left: direction * list.current.clientWidth * 0.8, behavior: 'smooth' });
  return <>
    {expanded && <button type="button" className="secondary back-link" onClick={toggle}>← All categories</button>}
    <div className="category-head"><h2 className="title-case">{expanded ? title
      : <button type="button" className="category-link" aria-label={'Show all ' + title} onClick={toggle}>{title}<span aria-hidden="true"> ›</span></button>}</h2>
      <span className="category-count">{count}</span>
      {!expanded && (edges.start || edges.end) && <span className="carousel-arrows">
        <button type="button" className="icon-button" aria-label={'Scroll ' + title + ' back'} disabled={!edges.start} onClick={() => move(-1)}>‹</button>
        <button type="button" className="icon-button" aria-label={'Scroll ' + title + ' forward'} disabled={!edges.end} onClick={() => move(1)}>›</button>
      </span>}</div>
    <ul className={'collection-grid' + (expanded ? ' expanded' : '')} ref={list}>{children}</ul>
  </>;
}

function confirmationId() {
  const bytes = crypto.getRandomValues(new Uint8Array(16));
  bytes[6] = (bytes[6] & 0x0f) | 0x40;
  bytes[8] = (bytes[8] & 0x3f) | 0x80;
  const hex = Array.from(bytes, byte => byte.toString(16).padStart(2, '0')).join('');
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-');
}

function App() {
  const [status, setStatus] = useState<Readiness>();
  const voiceMic = useRef<HTMLButtonElement>(null);
  const [query, setQuery] = useState('');
  const [catalog, setCatalog] = useState<Catalog>();
  const [deleted, setDeleted] = useState(false);
  const [showAdd, setShowAdd] = useState(false);
  const [addSeed, setAddSeed] = useState<Record<string, string>>();
  const [addRevision, setAddRevision] = useState(0);
  const [refresh, setRefresh] = useState(0);
  const [items, setItems] = useState<(Asset & AssetPrice)[]>([]);
  const [searchError, setSearchError] = useState('');
  const [loading, setLoading] = useState(true);
  const [selected, setSelected] = useState<string>();
  const [voiceEdit, setVoiceEdit] = useState<string>();
  const [openCategory, setOpenCategory] = useState<string>();
  const [fields, setFields] = useState<Fields>({ name: '', category: '' });
  const [draft, setDraft] = useState<Draft>();
  const currentDraft = useRef(draft);
  currentDraft.current = draft;
  const [busy, setBusy] = useState(false);
  const [voiceSession, setVoiceSession] = useState(0);
  const submitting = useRef(false);
  const [saveError, setSaveError] = useState('');
  const [saved, setSaved] = useState('');

  const [actionTarget, setActionTarget] = useState<HTMLDivElement | null>(null);
  const [hasEditor, setHasEditor] = useState(false);
  const [choiceOpen, setChoiceOpen] = useState(false);
  const editorCancel = useRef<(() => void) | undefined>(undefined);
  const layer = useRef<HTMLDivElement>(null);
  const libraryScroll = useRef(0);
  const restoreLibrary = useRef(false);
  const libraryAsset = useRef<string | undefined>(undefined);
  const openEditor = useCallback((cancel: () => void) => {
    editorCancel.current = cancel; setHasEditor(true);
  }, []);
  const closeEditor = useCallback(() => { editorCancel.current = undefined; setHasEditor(false); }, []);
  const openAction = Boolean(showAdd || draft || hasEditor || choiceOpen);
  function openAsset(id: string) {
    if (!selected) { libraryScroll.current = window.scrollY; libraryAsset.current = id; }
    setSelected(id);
    window.scrollTo({ top: 0 });
  }
  function backToLibrary() {
    restoreLibrary.current = true;
    setSelected(undefined);
  }
  useEffect(() => {
    if (selected || loading || !restoreLibrary.current) return;
    const frame = requestAnimationFrame(() => {
      const card = document.querySelector<HTMLButtonElement>('[data-asset-id="' + libraryAsset.current + '"]');
      (card ?? document.querySelector<HTMLInputElement>('#search'))?.focus({ preventScroll: true });
      window.scrollTo({ top: libraryScroll.current });
      restoreLibrary.current = false;
    });
    return () => cancelAnimationFrame(frame);
  }, [selected, loading, items]);

  function closeAction() {
    if (submitting.current) return;
    editorCancel.current?.();
    setHasEditor(false); setShowAdd(false); setDraft(undefined); setSaveError('');
    setChoiceOpen(false); setVoiceSession(value => value + 1);
  }
  useEffect(() => {
    if (!openAction) return;
    const active = document.activeElement as HTMLElement;
    const name = active?.getAttribute('aria-label') || active?.textContent || '';
    const timer = requestAnimationFrame(() => {
      const first = layer.current?.querySelector<HTMLElement>('.dialog-surface h2, .dialog-surface h3, [aria-label="Matching assets"] button');
      if (first) { first.tabIndex = -1; first.focus(); }
    });
    const previousOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    function keyboard(event: KeyboardEvent) {
      if (event.key === 'Escape') { event.preventDefault(); closeAction(); }
      if (event.key !== 'Tab') return;
      const nodes = [...(layer.current?.querySelectorAll<HTMLElement>('button:not(:disabled), input:not(:disabled), select:not(:disabled), textarea:not(:disabled), [tabindex="0"]') ?? [])]
        .filter(node => node.tabIndex >= 0 && node.getClientRects().length > 0 && !node.closest('[hidden]'));
      const first = nodes[0], last = nodes.at(-1);
      if (event.shiftKey && (document.activeElement === first || !nodes.includes(document.activeElement as HTMLElement))) {
        event.preventDefault(); last?.focus();
      } else if (!event.shiftKey && (document.activeElement === last || !nodes.includes(document.activeElement as HTMLElement))) {
        event.preventDefault(); first?.focus();
      }
    }
    document.addEventListener('keydown', keyboard);
    return () => {
      cancelAnimationFrame(timer);
      document.body.style.overflow = previousOverflow;
      document.removeEventListener('keydown', keyboard);
      requestAnimationFrame(() => {
        const replacement = [...document.querySelectorAll<HTMLElement>('button')].find(button =>
          (button.getAttribute('aria-label') || button.textContent || '') === name && button.getClientRects().length > 0);
        (active?.isConnected ? active : replacement)?.focus();
      });
    };
  }, [openAction]);

  const reviewHeading = useRef<HTMLHeadingElement>(null);

  useEffect(() => {
    const request = new AbortController();
    async function poll() {
      try {
        setStatus(await api<Readiness>('/status', undefined, request.signal));
      } catch {
        if (!request.signal.aborted) setStatus({ storage: 'unavailable', voice: 'unavailable' });
      }
    }
    void poll();
    const timer = window.setInterval(poll, 5000);
    return () => { request.abort(); window.clearInterval(timer); };
  }, []);

  useEffect(() => {
    const request = new AbortController();
    api<Catalog>('/product-catalog', undefined, request.signal).then(setCatalog).catch(() => {});
    return () => request.abort();
  }, []);

  useEffect(() => {
    const request = new AbortController();
    setLoading(true);
    setSearchError('');
    const load = () => {
      api<{ items: Asset[] }>('/assets?q=' + encodeURIComponent(query) + (deleted ? '&deleted=true' : ''), undefined, request.signal)
        .then(result => setItems(result.items))
        .catch(error => { if (!request.signal.aborted) setSearchError(error.message); })
        .finally(() => { if (!request.signal.aborted) setLoading(false); });
    };
    const timer = window.setTimeout(load, 180);
    const poll = window.setInterval(load, 3500);
    return () => { request.abort(); window.clearTimeout(timer); window.clearInterval(poll); };
  }, [query, refresh, deleted]);

  useEffect(() => {
    if (!draft) return;
    const heading = [...(layer.current?.querySelectorAll<HTMLElement>('.dialog-surface h2') ?? [])]
      .find(node => node.getClientRects().length > 0);
    if (heading) { heading.tabIndex = -1; heading.focus(); }
  }, [draft]);

  // The same form content keeps its request ID, so retrying after a lost response cannot save twice.
  const lastSave = useRef<{ key: string; requestId: string } | undefined>(undefined);
  function reviewLibrary(mutation: LibraryMutation) {
    if (submitting.current) return;
    setSaved('');
    setSaveError('');
    // Deleting or restoring an asset still asks first. Everything else saves directly and shows the saved record.
    if (mutation.action === 'delete_asset' || mutation.action === 'restore_asset') {
      setDraft({ action: 'library', requestId: confirmationId(), mutation });
      return;
    }
    const key = JSON.stringify([mutation.action, mutation.assetId, mutation.expectedVersion, mutation.fields]);
    if (lastSave.current?.key !== key) lastSave.current = { key, requestId: confirmationId() };
    currentDraft.current = { action: 'library', requestId: lastSave.current.requestId, mutation };
    void confirm(lastSave.current.requestId, true);
  }

  async function confirm(expectedRequestId?: string, direct = false): Promise<string | undefined> {
    const draft = currentDraft.current;
    if (!draft || submitting.current || (expectedRequestId && draft.requestId !== expectedRequestId)) {
      return 'The draft changed. Review the current draft before confirming.';
    }
    if (draft.action === 'set_warranty' && !draft.fields.expiresOn) {
      return 'I still need the warranty expiry. Say a date or pick it in the form.';
    }
    if (draft.action === 'record_service' && (!draft.fields.completedOn || draft.nextUnclear
        || (draft.fields.nextOn && draft.fields.nextOn < draft.fields.completedOn))) {
      return 'Review the completed date and the optional next service date before confirming.';
    }
    submitting.current = true;
    setBusy(true);
    setSaveError('');
    try {
      const result = await api<{ assetId: string; message: string }>('/confirmations', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(draft.action === 'library' ? {
          requestId: draft.requestId, fields: draft.mutation.fields, action: draft.mutation.action,
          assetId: draft.mutation.assetId, expectedVersion: draft.mutation.expectedVersion,
        } : {
          requestId: draft.requestId, fields: draft.fields, action: draft.action,
          ...(draft.action === 'set_warranty' ? { assetId: draft.assetId, expectedVersion: draft.expectedVersion } : {}),
          ...(draft.action === 'record_service' ? { assetId: draft.assetId } : {}),
        }),
      });
      setDraft(undefined);
      editorCancel.current?.();
      setHasEditor(false);
      if (draft.action === 'add_asset' || (draft.action === 'library' && draft.mutation.action === 'add_asset')) {
        setShowAdd(false);
        setFields({ name: '', category: '' });
        setAddSeed(undefined);
      }
      setSaved(result.message);
      lastSave.current = undefined;
      if (!expectedRequestId || direct) setVoiceSession(value => value + 1);
      if (draft.action === 'library' && draft.mutation.action === 'delete_asset') {
        restoreLibrary.current = true;
        setSelected(undefined);
      } else {
        setDeleted(false);
        openAsset(result.assetId);
      }
      setRefresh(value => value + 1);
      return result.message;
    } catch (error) {
      if (draft.action === 'set_warranty' && error instanceof ApiError && error.code === 'stale_warranty') {
        const currentWarranty = error.currentWarranty ?? null;
        setDraft({ ...draft, requestId: confirmationId(), currentWarranty, expectedVersion: currentWarranty?.version ?? 0 });
        setRefresh(value => value + 1);
      }
      const message = error instanceof Error ? error.message : 'The save could not be verified. Try again.';
      setSaveError(message);
      return message;
    } finally {
      submitting.current = false;
      setBusy(false);
    }
  }

  function leaveReview(clear: boolean) {
    if (clear) {
      setFields({ name: '', category: '' });
      if (draft && (draft.action !== 'add_asset' || draft.duplicates)) setVoiceSession(value => value + 1);
    }
    setSaveError('');
    setDraft(undefined);
  }

  const answerRef = useRef<((text: string, correction: boolean) => Promise<string>) | undefined>(undefined);
  function reviewVoice(proposed: Fields, duplicates: Asset[], profile?: Record<string, string>) {
    const seed: Record<string, string> = { product: proposed.name, category: proposed.category, ...profile };
    setAddSeed(seed);
    setAddRevision(value => value + 1);
    setShowAdd(true);
    setDraft(undefined);
    setSaved('');
    setSaveError('');
    const missing = [['brand', 'the brand'], ['purchasePrice', 'the price'], ['purchaseSource', 'where you purchased it']]
      .filter(([key]) => !seed[key]).map(([, label]) => label);
    if (missing.length) return 'Please tell me ' + missing.join(', ') + '.';
    const product = catalog?.categories.flatMap(group => group.products).find(item =>
      [item.name, ...item.aliases].some(alias => alias.toLowerCase() === seed.product.toLowerCase()));
    return product?.specifications.length ? 'Would you like to add detailed specifications such as ' + (product.keySpecifications ?? product.specifications).join(', ') + '?'
      : 'Say save, or tap Save, when you are ready. You can add specifications or change other details anytime.';

  }

  function invalidateVoiceDraft() {
    if (draft && (draft.action !== 'add_asset' || draft.duplicates)) {
      setSaveError('');
      setDraft(undefined);
      setFields({ name: '', category: '' });
    }
  }

  function reviewWarranty(proposal: WarrantyProposal) {
    if (submitting.current) return;
    if (selected !== proposal.assetId) openAsset(proposal.assetId);
    setSaveError('');
    setSaved('');
    // The saved provider and description are shown so they can be kept or changed with the date.
    setDraft({ ...proposal, requestId: confirmationId(), fields: { provider: proposal.currentWarranty?.provider ?? '',
      terms: proposal.currentWarranty?.terms ?? '', ...proposal.fields } });
  }

  function manualWarranty(asset: Detail) {
    reviewWarranty({
      type: 'draft', action: 'set_warranty', assetId: asset.id, assetName: asset.name,
      // An expired warranty is not offered again as the new date: a new date means an extended warranty.
      fields: { expiresOn: asset.warranty && asset.warranty.expiresOn >= new Date().toLocaleDateString('en-CA') ? asset.warranty.expiresOn : '' },
      expectedVersion: asset.warranty?.version ?? 0, currentWarranty: asset.warranty,
    });
  }

  function editWarranty(draft: WarrantyDraft, changes: Partial<WarrantyDraft['fields']>) {
    setDraft({ ...draft, requestId: confirmationId(), fields: { ...draft.fields, ...changes } });
  }

  function reviewService(proposal: ServiceProposal) {
    if (submitting.current) return;
    if (selected !== proposal.assetId) openAsset(proposal.assetId);
    setSaveError('');
    setSaved('');
    setDraft({ ...proposal, requestId: confirmationId() });
  }

  function manualService(asset: Detail) {
    reviewService({
      type: 'draft', action: 'record_service', assetId: asset.id, assetName: asset.name,
      fields: { completedOn: '', nextOn: '', description: '' }, nextUnclear: false, nextFromInterval: false,
    });
  }

  function editService(requestId: string, fields: ServiceFields, nextUnclear: boolean, nextFromInterval: boolean) {
    if (currentDraft.current?.requestId !== requestId) return;
    setDraft(current => current?.action === 'record_service' && current.requestId === requestId
      ? { ...current, requestId: confirmationId(), fields, nextUnclear, nextFromInterval }
      : current);
  }

  return <ActionWorkspace.Provider value={{ target: actionTarget, open: openEditor, close: closeEditor, answerRef }}>
    <header inert={openAction}><div className="shell masthead"><span className="brand-mark" aria-hidden="true">⌂</span>
      <div><strong>OwnWise</strong><span>Household inventory</span></div><Profile /></div></header>
    <main className="shell workspace" inert={openAction}>
      {status?.storage === 'unavailable' && <p role="alert">Storage is unavailable. Try again shortly.</p>}
      {saved && <p role="status" className="saved-message">{saved}</p>}
      {saveError && !openAction && <p role="alert" className="page-error">{saveError}</p>}
      <div hidden={Boolean(selected)}>
        <section aria-label="Asset search">
          <div className="library-title"><h1>{deleted ? 'Deleted assets' : 'Asset library'}</h1></div>
          {deleted && <p className="hint">Deleted assets can be restored for 90 days. After that they are removed permanently.</p>}
          <div className="library-toolbar">
            <div className="search-box">
              <label className="sr-only" htmlFor="search">Search by name or category</label>
              <input id="search" type="search" maxLength={320} placeholder="Search assets" value={query} onChange={event => setQuery(event.target.value)} />
              <button type="button" className="search-mic" aria-label="Speak a request" title="Speak a request"
                disabled={status?.voice !== 'ready' || busy} onClick={() => voiceMic.current?.click()}>
                <svg viewBox="0 0 24 24" width="20" height="20" fill="none" stroke="currentColor" strokeWidth="2" aria-hidden="true">
                  <rect x="9" y="3" width="6" height="12" rx="3"/><path d="M5 11v1a7 7 0 0 0 14 0v-1M12 19v3"/></svg>
              </button>
            </div>
            <button onClick={() => { setAddSeed(undefined); setAddRevision(value => value + 1); setShowAdd(true); }}>+ Add asset</button>
          </div>
          {loading ? <p role="status">Searching…</p> : searchError ?
            <p role="alert">{searchError} <button className="secondary" onClick={() => setRefresh(value => value + 1)}>Retry search</button></p>
            : openCategory && !items.some(asset => (asset.category ?? 'Uncategorized') === openCategory) ? <>
              {/* A category's page stays on that category, also for its deleted assets and for searches. */}
              <button type="button" className="secondary back-link" onClick={() => setOpenCategory(undefined)}>← All categories</button>
              <p>{deleted ? 'No deleted assets' : 'No matching assets'} in {openCategory}.</p>
            </> : items.length === 0 ? <p>No matching assets.</p> :
              // Alphabetical, with "Other / Custom" and uncategorized items always last.
              [...new Set(items.map(asset => asset.category ?? 'Uncategorized'))]
                .sort((a, b) => Number(/^(?:other|uncategorized)/i.test(a)) - Number(/^(?:other|uncategorized)/i.test(b)) || a.localeCompare(b))
                .filter(category => !openCategory || category === openCategory).map(category => {
                const theme = catalog?.categories.find(group => group.name === category)?.color;
                const group = items.filter(asset => (asset.category ?? 'Uncategorized') === category);
                return <section className="category-group" key={category} aria-label={category}
                  style={theme ? { '--theme-bg': theme.background, '--theme-ink': theme.ink } as CSSProperties : undefined}>
                  <Carousel title={category} count={group.length} expanded={openCategory === category}
                    toggle={() => { setOpenCategory(openCategory === category ? undefined : category); window.scrollTo({ top: 0 }); }}>
                    {group.map(asset => <li key={asset.id}>
                      <button className="asset-card" data-asset-id={asset.id} onClick={() => openAsset(asset.id)}>
                        <ProductVisual id={asset.id} hasImage={asset.hasImage} product={asset.product || asset.name}
                          version={asset.version} category={category} catalog={catalog} deleted={deleted} />
                        <span className="card-caption"><strong className="title-case">{asset.product || asset.name}</strong>
                          {asset.nickname && <span className="card-nickname">{asset.nickname}</span>}
                          {/* Kept for assistive technology and search by identity; the card shows brand and price. */}
                          <span className="sr-only">{asset.displayName || asset.name}</span>
                          {asset.brand && <span className="card-meta">{asset.brand}</span>}</span>
                      </button>
                    </li>)}
                  </Carousel>
                </section>; })}
          <p className="library-footer"><button className="link-button" onClick={() => { setDeleted(!deleted); setQuery(''); }}>
            {deleted ? '← Active assets' : openCategory ? 'Deleted assets in ' + openCategory : 'Deleted assets'}</button></p>
        </section>
      </div>
      {selected && <AssetDetail key={selected} id={selected} refresh={refresh} close={backToLibrary}
        reviewWarranty={manualWarranty} reviewService={manualService} reviewLibrary={reviewLibrary} catalog={catalog} deleted={deleted} busy={busy}
        voiceEdit={voiceEdit === selected} voiceEditOpened={() => setVoiceEdit(undefined)} />}
    </main>
    <div ref={layer} className={'interaction-layer' + (openAction ? ' is-open' : '')}
      role={openAction ? 'dialog' : undefined} aria-modal={openAction ? true : undefined}
      aria-label={openAction ? (choiceOpen && !draft ? 'Choose an asset' : 'Asset action') : undefined}>
      {openAction && <div className="dialog-backdrop" aria-hidden="true" />}
      <div className="dialog-surface" hidden={!showAdd && !draft && !hasEditor}>
        <button className="dialog-close secondary" aria-label="Close dialog" disabled={busy} onClick={closeAction}>×</button>
        <section className="action-content" aria-label="Manual asset entry">
          {draft?.action === 'library' ? <LibraryReview mutation={draft.mutation} busy={busy} save={() => void confirm()}
            cancel={closeAction} /> :
          draft?.action === 'record_service' ? <ServiceReview key={draft.assetId} draft={draft} busy={busy}
            edit={(fields, unclear, interval) => editService(draft.requestId, fields, unclear, interval)}
            confirm={() => void confirm()} cancel={closeAction} /> :
          draft?.action === 'set_warranty' ? <form onSubmit={event => { event.preventDefault(); void confirm(); }}>
            <h2 ref={reviewHeading} tabIndex={-1}>{draft.assetName} · Review warranty expiry</h2>
            {!draft.fields.expiresOn && draft.summary && <p id="expiry-help">{draft.summary}</p>}
            {draft.currentWarranty && draft.currentWarranty.expiresOn < new Date().toLocaleDateString('en-CA') &&
              <p role="status" className="expired-note">The warranty expired on {displayDate(draft.currentWarranty.expiresOn)}. Enter a new expiry to add an extended warranty.</p>}
            <div className="form-grid">
              <div className="field"><label htmlFor="current-expiry">Current expiry</label>
                <input id="current-expiry" readOnly disabled value={draft.currentWarranty ? expiryText(draft.currentWarranty.expiresOn) : 'No saved date'} /></div>
              <div className="field"><label htmlFor="expiry">Proposed expiry</label>
                <input id="expiry" aria-describedby={!draft.fields.expiresOn && draft.summary ? "expiry-help" : undefined} type="date" required min="0001-01-01" max="9999-12-31"
                  value={draft.fields.expiresOn} disabled={busy}
                  onChange={event => editWarranty(draft, { expiresOn: event.target.value })} /></div>
              {draft.fields.expiresOn && draft.fields.expiresOn < new Date().toLocaleDateString('en-CA') &&
                <p role="status" className="field wide expired-note">{displayDate(draft.fields.expiresOn)} is already in the past. Check the year before confirming.</p>}
              <div className="field"><label htmlFor="warranty-provider">Provider <span>(optional)</span></label>
                <input id="warranty-provider" maxLength={160} placeholder="Who gives the warranty" value={draft.fields.provider ?? ''} disabled={busy}
                  onChange={event => editWarranty(draft, { provider: event.target.value })} /></div>
              <div className="field wide"><label htmlFor="warranty-terms">Description <span>(optional)</span></label>
                <textarea id="warranty-terms" rows={2} maxLength={2000} placeholder="What it covers" value={draft.fields.terms ?? ''} disabled={busy}
                  onChange={event => editWarranty(draft, { terms: event.target.value })} /></div>
            </div>
            <div className="actions">
              <button type="submit" disabled={busy || !draft.fields.expiresOn}>{busy ? 'Saving…' : 'Confirm warranty'}</button>
              <button type="button" className="secondary" disabled={busy} onClick={closeAction}>Cancel</button>
            </div>
          </form> : draft ? <>
            <h2 ref={reviewHeading} tabIndex={-1}>Review asset</h2>
            <dl>
              <dt>Name</dt><dd>{draft.fields.name}</dd>
              <dt>Category</dt><dd>{draft.fields.category || 'Uncategorized'}</dd>
            </dl>
            {draft.duplicates && draft.duplicates.length > 0 && <div>
              <p>Possible matches already saved</p>
              <ul className="assets">{draft.duplicates.map(asset => <li key={asset.id}>
                <button className="asset" disabled={busy} onClick={() => setSelected(asset.id)}>
                  <strong>{asset.name}</strong><span>{asset.displayName !== asset.name ? asset.displayName + ' · ' : ''}
                    {asset.category ?? 'Uncategorized'} · {asset.id.slice(0, 8)}</span>
                </button>
              </li>)}</ul>
            </div>}
            <div className="actions">
              <button onClick={() => void confirm()} disabled={busy}>{busy ? 'Saving…' : 'Confirm and save'}</button>
              <button className="secondary" onClick={() => {
                setAddSeed({ product: fields.name, category: fields.category });
                setAddRevision(value => value + 1);
                setShowAdd(true);
                leaveReview(false);
              }} disabled={busy}>Edit</button>
              <button className="secondary" onClick={closeAction} disabled={busy}>Cancel</button>
            </div>
          </> : null}
          <div hidden={!showAdd || Boolean(draft)}>
            {showAdd && <ProductForm key={addRevision} catalog={catalog} draftSeed={addSeed} answerRef={addSeed ? answerRef : undefined}
              review={reviewLibrary} cancel={closeAction} />}
          </div>
          <div ref={setActionTarget} hidden={Boolean(draft)} />
          {draft && hasEditor && <button className="secondary" onClick={() => { setDraft(undefined); setSaveError(''); }}>Back to form</button>}
          {saveError && <p role="alert">{saveError}</p>}

        </section>
      </div>
      <VoiceEntry key={voiceSession} state={status?.voice} locked={busy} micRef={voiceMic}
        selectedAssetId={selected} pendingRequestId={draft?.requestId}
        warrantyAwaitingDate={draft?.action === 'set_warranty' && !draft.fields.expiresOn ? draft.assetId : undefined}
        onAnswer={(showAdd || hasEditor) && !draft ? (text, correction) => answerRef.current?.(text, correction) : undefined} onChoicesChange={setChoiceOpen} onOpenAsset={id => { setDeleted(false); openAsset(id); }}
        onEdit={id => { setDeleted(false); openAsset(id); setVoiceEdit(id); }} formAnswer={text => answerRef.current?.(text, false)} onConfirm={confirm} onDraft={reviewVoice} onWarranty={reviewWarranty} onService={reviewService} onChange={invalidateVoiceDraft} />
    </div>
  </ActionWorkspace.Provider>;
}

createRoot(document.getElementById('root')!).render(<App />);
