import { useState } from 'react';
import { displayDate } from './api';
import { Combo } from './Combo';
import type { ServiceFields, ServiceProposal } from './api';

const UNITS = ['days', 'weeks', 'months', 'years'] as const;
type Unit = typeof UNITS[number];

/** The date a number of days, weeks, months or years after another; a month end stays within its month. */
function after(start: string, count: number, unit: Unit) {
  const [year, month, day] = start.split('-').map(Number);
  if (unit === 'days' || unit === 'weeks') {
    return new Date(Date.UTC(year, month - 1, day + count * (unit === 'weeks' ? 7 : 1))).toISOString().slice(0, 10);
  }
  const months = (year * 12 + month - 1) + count * (unit === 'years' ? 12 : 1);
  const lastDay = new Date(Date.UTC(Math.floor(months / 12), months % 12 + 1, 0)).getUTCDate();
  return new Date(Date.UTC(Math.floor(months / 12), months % 12, Math.min(day, lastDay))).toISOString().slice(0, 10);
}

export function ServiceReview({ draft, busy, edit, confirm, cancel }: {
  draft: Omit<ServiceProposal, 'type'>;
  busy: boolean;
  edit: (fields: ServiceFields, nextUnclear: boolean, nextFromInterval: boolean) => void;
  confirm: () => void;
  cancel: () => void;
}) {
  const [count, setCount] = useState('');
  const [unit, setUnit] = useState<Unit>('months');
  const { fields, nextUnclear, nextFromInterval } = draft;

  // The next date follows the interval as soon as both the completed date and a number are there.
  function schedule(completedOn: string, number: string, every: Unit) {
    const value = Number(number);
    if (completedOn && Number.isInteger(value) && value >= 1 && value <= 1200) {
      edit({ ...fields, completedOn, nextOn: after(completedOn, value, every) }, false, true);
    } else edit({ ...fields, completedOn, nextOn: number ? '' : fields.nextOn }, nextUnclear && !number, false);
  }

  return <form onSubmit={event => { event.preventDefault(); confirm(); }}>
    <h2>{draft.assetName} · Review completed service</h2>
    {(!fields.completedOn || nextUnclear) && draft.summary && <p>{draft.summary}</p>}
    <label htmlFor="completedOn">Completed date</label>
    <input id="completedOn" type="date" required min="0001-01-01" max="9999-12-31" value={fields.completedOn}
      disabled={busy} onChange={event => {
        if (count) schedule(event.target.value, count, unit);
        else edit({ ...fields, completedOn: event.target.value, nextOn: nextFromInterval ? '' : fields.nextOn },
          nextUnclear || nextFromInterval, false);
      }} />
    {fields.completedOn && <p>{displayDate(fields.completedOn)}</p>}
    <label htmlFor="nextOn">Next service date <span>(optional)</span></label>
    <div className="next-service">
      <input id="nextOn" type="date" min={fields.completedOn || '0001-01-01'} max="9999-12-31" value={fields.nextOn}
        disabled={busy} onChange={event => {
          setCount('');
          edit({ ...fields, nextOn: event.target.value }, false, false);
        }} />
      <span className="next-service-or">or after</span>
      <input aria-label="Interval number" type="number" inputMode="numeric" min={1} max={1200} step={1} placeholder="6"
        value={count} disabled={busy} onChange={event => { setCount(event.target.value); schedule(fields.completedOn, event.target.value, unit); }} />
      <Combo id="interval-unit" label="Interval unit" hideLabel allowOther={false} disabled={busy} value={unit} options={[...UNITS]}
        set={value => { const next = value as Unit; setUnit(next); if (count) schedule(fields.completedOn, count, next); }} />
      {(fields.nextOn || count || nextUnclear) && <button type="button" className="icon-button" aria-label="Clear next service date"
        title="Clear next service date" disabled={busy} onClick={() => { setCount(''); edit({ ...fields, nextOn: '' }, false, false); }}>×</button>}
    </div>
    {fields.nextOn && <p>{displayDate(fields.nextOn)}</p>}
    <label htmlFor="service-description">Description <span>(optional)</span></label>
    <textarea id="service-description" maxLength={500} value={fields.description} disabled={busy}
      onChange={event => edit({ ...fields, description: event.target.value }, nextUnclear, nextFromInterval)} />
    <div className="actions">
      <button type="submit" disabled={busy || !fields.completedOn || nextUnclear || Boolean(count && !fields.nextOn) || Boolean(fields.nextOn && fields.nextOn < fields.completedOn)}>{busy ? 'Saving…' : 'Confirm service'}</button>
      <button className="secondary" type="button" disabled={busy} onClick={cancel}>Cancel</button>
    </div>
  </form>;
}
