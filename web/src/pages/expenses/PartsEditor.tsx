import { useEffect, useId, useMemo, useState } from 'react';
import { EventOption, ExpenseCategory, ExpenseOptions, Part, emptyPart, fundShort, partsTotal, toCents, useExpenseOptions, dollars } from '../../lib/expenses';
import { CheckIcon, PlusIcon, SearchIcon, btn, card, field, label } from '../admin/finance/ui';
import { errMsg } from '../../lib/webinars';

const OLDER = 'older';
const TOP = 4;

const pill = 'inline-flex min-h-[44px] items-center gap-1.5 rounded-full border px-4 text-sm font-medium transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-purple-600';
const pillOn = `${pill} border-purple-600 bg-purple-50 text-purple-800`;
const pillOff = `${pill} border-gray-300 bg-white text-gray-700 hover:bg-gray-50`;

/**
 * Where "An older event…" gets its list. `on`: the older list is wanted. Left out, the editor asks
 * the shoppers' endpoint itself; a treasurer's form passes its own fund's list instead.
 */
export type OlderEvents = { on: boolean; turnOn: () => void; events: EventOption[] | undefined; loading: boolean; error: string | null };

/**
 * What a receipt was for: one card per part, each with what it was for, a category and an amount,
 * and a line saying whether the parts add up to the total. `fundCode` limits "For" to one fund.
 */
export default function PartsEditor({ options, total, parts, onChange, fundCode, older: given }: {
  options: ExpenseOptions;
  total: string;
  parts: Part[];
  onChange: (p: Part[]) => void;
  fundCode?: string;
  older?: OlderEvents;
}) {
  // "An older event…" reloads the list with up to a year of events. Turned on by itself when a
  // part being fixed names an event older than the usual list.
  const [olderOn, setOlderOn] = useState(false);
  const olderQ = useExpenseOptions(true, olderOn && !given);
  const older: OlderEvents = given ?? {
    on: olderOn,
    turnOn: () => setOlderOn(true),
    events: olderQ.data?.events,
    loading: olderQ.isLoading,
    error: olderQ.error ? errMsg(olderQ.error) : null,
  };
  const events = (older.on && older.events ? older.events : options.events)
    .filter((e) => !fundCode || e.fundCode === fundCode);
  const funds = options.funds.filter((f) => !fundCode || f.code === fundCode);

  const turnOn = older.turnOn;
  useEffect(() => {
    const missing = parts.some((p) => p.eventId !== null && !options.events.some((e) => e.id === p.eventId));
    if (missing) turnOn();
  }, [parts, options.events]); // eslint-disable-line react-hooks/exhaustive-deps

  const set = (i: number, patch: Partial<Part>) => onChange(parts.map((p, j) => (j === i ? { ...p, ...patch } : p)));
  const remove = (i: number) => onChange(parts.filter((_, j) => j !== i));

  const totalCents = toCents(total);
  const sum = partsTotal(parts);
  const diff = totalCents === null ? null : totalCents - sum;

  return (
    <div className="space-y-3">
      {parts.map((p, i) => (
        <PartCard key={i} index={i} part={p} count={parts.length} events={events} funds={funds}
          olderError={older.on ? older.error : null} loadingOlder={older.on && older.loading}
          onOlder={older.turnOn} onChange={(patch) => set(i, patch)} onRemove={() => remove(i)} />
      ))}

      <button type="button" onClick={() => onChange([...parts, emptyPart()])}
        className="flex min-h-[48px] w-full items-center justify-center gap-2 rounded-2xl border-2 border-dashed border-gray-300 bg-white text-sm font-semibold text-purple-700 hover:border-purple-400 hover:bg-purple-50 focus-visible:outline focus-visible:outline-2 focus-visible:outline-purple-600">
        <PlusIcon /> Add another part
      </button>

      {diff !== null && totalCents! > 0 && (
        diff === 0 ? (
          <p className="flex items-center gap-2 rounded-xl bg-emerald-50 px-3 py-2.5 text-sm font-medium text-emerald-800" role="status">
            <CheckIcon className="h-4 w-4 flex-shrink-0" /> The parts add up to the total, {dollars(sum / 100)}.
          </p>
        ) : (
          <p className="rounded-xl bg-amber-50 px-3 py-2.5 text-sm font-medium text-amber-900" role="status">
            {diff > 0
              ? `${dollars(diff / 100)} of the ${dollars(totalCents! / 100)} is not in a part yet.`
              : `The parts are ${dollars(-diff / 100)} more than the total of ${dollars(totalCents! / 100)}.`}
          </p>
        )
      )}
    </div>
  );
}

function PartCard({ index, part: p, count, events, funds, olderError, loadingOlder, onOlder, onChange, onRemove }: {
  index: number;
  part: Part;
  count: number;
  events: ExpenseOptions['events'];
  funds: ExpenseOptions['funds'];
  olderError: string | null;
  loadingOlder: boolean;
  onOlder: () => void;
  onChange: (patch: Partial<Part>) => void;
  onRemove: () => void;
}) {
  const id = useId();
  const [browsing, setBrowsing] = useState(false);
  const [search, setSearch] = useState('');

  const forValue = p.eventId !== null ? `e:${p.eventId}` : p.fundCode ? `f:${p.fundCode}` : '';
  const fund = funds.find((f) => f.code === p.fundCode) ?? null;
  const categories: ExpenseCategory[] = fund?.categories ?? [];
  const chosen = categories.find((c) => c.id === p.categoryId) ?? null;
  const top = useMemo(() => {
    const first = categories.slice(0, TOP);
    return chosen && !first.includes(chosen) ? [...first, chosen] : first;
  }, [categories, chosen]);
  const found = categories.filter((c) => c.name.toLowerCase().includes(search.trim().toLowerCase()));

  const pickFor = (value: string) => {
    if (value === OLDER) { onOlder(); return; }
    let code: string | null = null;
    let eventId: number | null = null;
    if (value.startsWith('e:')) {
      eventId = Number(value.slice(2));
      code = events.find((e) => e.id === eventId)?.fundCode ?? null;
    } else if (value.startsWith('f:')) {
      code = value.slice(2);
    }
    // A category belongs to one fund, so it goes when the fund changes.
    const keep = code === p.fundCode ? p.categoryId : null;
    onChange({ fundCode: code, eventId, categoryId: keep });
  };

  const pick = (c: ExpenseCategory) => {
    onChange({ categoryId: c.id, description: c.other ? p.description : '' });
    setBrowsing(false);
    setSearch('');
  };

  const amountBad = p.amount.trim() !== '' && (toCents(p.amount) === null || toCents(p.amount) === 0);
  const eventKnown = p.eventId === null || events.some((e) => e.id === p.eventId);

  return (
    <fieldset className={`${card} p-4`}>
      <legend className="sr-only">Part {index + 1}</legend>
      <div className="flex items-center justify-between">
        <span className="text-xs font-semibold uppercase tracking-wider text-gray-500" aria-hidden="true">Part {index + 1}</span>
        {count > 1 && (
          <button type="button" onClick={onRemove} className={`${btn.quiet} min-h-[44px] px-2`}>
            Remove<span className="sr-only"> part {index + 1}</span>
          </button>
        )}
      </div>

      <div className="mt-2">
        <label htmlFor={`${id}-for`} className={label}>For</label>
        <select id={`${id}-for`} className={`${field} mt-1`} value={forValue} onChange={(e) => pickFor(e.target.value)}>
          <option value="" disabled>Choose…</option>
          {events.map((e) => (
            <option key={e.id} value={`e:${e.id}`}>{e.label}{e.cancelled ? ' (cancelled)' : ''}</option>
          ))}
          {!eventKnown && <option value={`e:${p.eventId}`}>The event chosen before</option>}
          {funds.map((f) => (
            <option key={f.code} value={`f:${f.code}`}>{fundShort(f.code, f.name)}, general (no event)</option>
          ))}
          <option value={OLDER}>{loadingOlder ? 'Loading older events…' : 'An older event…'}</option>
        </select>
        {olderError && <p className="mt-1 text-sm text-red-700" role="alert">{olderError}</p>}
      </div>

      <div className="mt-4">
        <div className={label} id={`${id}-cat`}>
          Category <span className="font-normal text-gray-500">· most used first</span>
        </div>
        {!fund ? (
          <p className="mt-1 text-sm text-gray-500">Choose what it was for first.</p>
        ) : (
          <div className="mt-2 flex flex-wrap gap-2" role="group" aria-labelledby={`${id}-cat`}>
            {top.map((c) => (
              <button key={c.id} type="button" aria-pressed={c.id === p.categoryId} onClick={() => pick(c)}
                className={c.id === p.categoryId ? pillOn : pillOff}>
                {c.id === p.categoryId && <CheckIcon className="h-4 w-4" />}{c.name}
              </button>
            ))}
            {categories.length > TOP && (
              <button type="button" aria-expanded={browsing} onClick={() => setBrowsing((b) => !b)}
                className={`${pill} border-dashed border-gray-400 bg-white text-gray-700 hover:bg-gray-50`}>
                More categories…
              </button>
            )}
          </div>
        )}
        {fund && browsing && (
          <div className="mt-3 rounded-xl border border-gray-200 bg-gray-50 p-3">
            <label htmlFor={`${id}-search`} className="sr-only">Search categories</label>
            <div className="relative">
              <SearchIcon className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-gray-400" />
              <input id={`${id}-search`} type="search" className={`${field} pl-9`} placeholder="Search categories"
                value={search} onChange={(e) => setSearch(e.target.value)} autoFocus />
            </div>
            <ul className="mt-2 max-h-60 overflow-y-auto">
              {found.map((c) => (
                <li key={c.id}>
                  <button type="button" onClick={() => pick(c)} aria-pressed={c.id === p.categoryId}
                    className="flex min-h-[44px] w-full items-center justify-between rounded-lg px-3 text-left text-sm text-gray-800 hover:bg-white focus-visible:outline focus-visible:outline-2 focus-visible:outline-purple-600">
                    {c.name}
                    {c.id === p.categoryId && <CheckIcon className="h-4 w-4 text-purple-700" />}
                  </button>
                </li>
              ))}
              {found.length === 0 && <li className="px-3 py-2 text-sm text-gray-500">No category matches.</li>}
            </ul>
          </div>
        )}
      </div>

      {chosen?.other && (
        <div className="mt-4">
          <label htmlFor={`${id}-desc`} className={label}>What was it?</label>
          <input id={`${id}-desc`} className={`${field} mt-1`} maxLength={200} value={p.description}
            onChange={(e) => onChange({ description: e.target.value })} placeholder="For example, gas for the stove" />
        </div>
      )}

      <div className="mt-4">
        <label htmlFor={`${id}-amount`} className={label}>Amount</label>
        <div className="relative mt-1">
          <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-gray-500" aria-hidden="true">$</span>
          <input id={`${id}-amount`} className={`${field} pl-7 tabular-nums`} inputMode="decimal" autoComplete="off"
            value={p.amount} onChange={(e) => onChange({ amount: e.target.value })} placeholder="0.00"
            aria-invalid={amountBad} aria-describedby={amountBad ? `${id}-amount-err` : undefined} />
        </div>
        {amountBad && <p id={`${id}-amount-err`} className="mt-1 text-sm text-red-700">Type an amount above zero, with at most two decimals.</p>}
      </div>
    </fieldset>
  );
}

/** Every part has what it was for, a category, a description when the category is Other, and an amount. */
export function partsReady(parts: Part[], options: ExpenseOptions): boolean {
  return parts.length > 0 && parts.every((p) => {
    if (!p.fundCode && p.eventId === null) return false;
    const cat = options.funds.find((f) => f.code === p.fundCode)?.categories.find((c) => c.id === p.categoryId);
    if (!cat) return false;
    if (cat.other && !p.description.trim()) return false;
    const cents = toCents(p.amount);
    return cents !== null && cents > 0;
  });
}
