import { useEffect, useRef, useState } from 'react';

/**
 * A styled dropdown with a search field inside it. Choosing "Other…" shows a text box on the same line
 * for a value that is not in the list.
 */
export function Combo({ id, label, value, options, set, required, placeholder = 'Choose…', allowOther = true, hideLabel, otherText, disabled }: {
  id: string; label: string; value: string; options: string[]; set: (value: string) => void;
  required?: boolean; placeholder?: string; allowOther?: boolean; hideLabel?: boolean; disabled?: boolean;
  /** Wording for the "not in the list" entry: the option, the closed dropdown, and the text box. */
  otherText?: { option: string; chosen: string; input: string };
}) {
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState('');
  const [forcedOther, setForcedOther] = useState(false);
  const root = useRef<HTMLDivElement>(null);
  const listed = options.find(option => option.toLowerCase() === value.trim().toLowerCase());
  // A saved or spoken value that is not in the list is shown as an "Other" entry.
  const other = allowOther && !listed && (forcedOther || (value.trim() !== '' && options.length > 0));
  // A value chosen elsewhere (for example the category set by picking a product) leaves the "Other" mode.
  useEffect(() => { if (listed) setForcedOther(false); }, [listed]);
  const filtered = options.filter(option => option.toLowerCase().includes(query.trim().toLowerCase()));

  useEffect(() => {
    if (!open) return;
    const outside = (event: MouseEvent) => { if (!root.current?.contains(event.target as Node)) setOpen(false); };
    document.addEventListener('mousedown', outside);
    return () => document.removeEventListener('mousedown', outside);
  }, [open]);

  function choose(option: string) {
    setForcedOther(false); set(option); setOpen(false); setQuery('');
    root.current?.querySelector<HTMLButtonElement>('.combo-trigger')?.focus();
  }

  return <div className={hideLabel ? 'field bare' : 'field'}>
    {!hideLabel && <label htmlFor={id}>{label}{required && <span aria-hidden="true"> *</span>}</label>}
    <div className={'combo-row' + (other ? ' has-other' : '')}>
      <div className="combo" ref={root} onKeyDown={event => {
        if (event.key === 'Escape' && open) { event.stopPropagation(); event.nativeEvent.stopImmediatePropagation(); setOpen(false); }
      }}>
        <button type="button" id={id} className="combo-trigger" disabled={disabled} aria-haspopup="listbox" aria-expanded={open} aria-label={hideLabel ? label : undefined}
          data-value={other ? '' : listed ?? ''} onClick={() => { setOpen(!open); setQuery(''); }}>
          <span className={other || listed ? undefined : 'combo-placeholder'}>{other ? otherText?.chosen ?? 'Other' : listed ?? placeholder}</span>
          <span aria-hidden="true" className="combo-arrow">▾</span>
        </button>
        {open && <div className="combo-popup">
          <input type="search" autoFocus aria-label={'Search ' + label.toLowerCase()} placeholder="Search" value={query}
            onChange={event => setQuery(event.target.value)}
            onKeyDown={event => { if (event.key === 'Enter') { event.preventDefault(); if (filtered.length === 1) choose(filtered[0]); } }} />
          <ul role="listbox" aria-label={label + ' options'}>
            {filtered.map(option => <li key={option}>
              <button type="button" role="option" aria-selected={!other && option === listed} onClick={() => choose(option)}>{option}</button>
            </li>)}
            {!filtered.length && <li className="combo-empty">No matches</li>}
            {allowOther && <li><button type="button" role="option" aria-selected={other} className="combo-other" onClick={() => {
              setForcedOther(true); if (listed) set(''); setOpen(false); setQuery('');
            }}>{otherText?.option ?? 'Other…'}</button></li>}
          </ul>
        </div>}
      </div>
      {other && <input disabled={disabled} aria-label={otherText?.input ?? 'Other ' + label.toLowerCase()} required={required || Boolean(otherText)} maxLength={160} autoFocus={forcedOther}
        placeholder={otherText?.input ?? 'Type the ' + label.toLowerCase()} value={value} onChange={event => set(event.target.value)} />}
    </div>
  </div>;
}
