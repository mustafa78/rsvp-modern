import { useEffect, useMemo, useRef, useState } from 'react';
import { FundCode, todayIso } from '../../../../lib/finance';
import {
  ExpenseOptions, FundOptions, Part, Receipt, centsToAmount, dollars, emptyPart, partsTotal, receiptForm, sendForm, shrinkImage, MAX_FILE_BYTES, FILE_TOO_LARGE,
  toCents, useFundOptions,
} from '../../../../lib/expenses';
import { errMsg } from '../../../../lib/webinars';
import PartsEditor, { partsReady } from '../../../expenses/PartsEditor';
import { Notice, btn, card, field, label } from '../ui';
import { fundShortName } from './ExpenseShell';

const ANOTHER = 'another';
const MAX_FILES = 3;

const isYearRefusal = (message: string) => message.startsWith('No open ') && message.includes(' year covers ');

/**
 * An expense the fund paid directly (a bill paid by check, a card in the fund's name): store, date,
 * total, an optional photo or PDF, and its parts, all in this fund. It is settled at once.
 */
export default function FundPaidForm({ code, onCancel, onSaved }: {
  code: FundCode; onCancel: () => void; onSaved: (message: string) => void;
}) {
  const recent = useFundOptions(code);
  const [older, setOlder] = useState(false);
  const olderQ = useFundOptions(code, true, older);

  if (recent.isLoading) return <div className={`${card} h-48 animate-pulse bg-gray-100`} aria-busy="true" aria-label="Loading" />;
  if (recent.error) return <Notice tone="error">{errMsg(recent.error)}</Notice>;
  return (
    <Form code={code} options={recent.data!} onCancel={onCancel} onSaved={onSaved}
      older={{
        on: older, turnOn: () => setOlder(true), events: olderQ.data?.events,
        loading: older && olderQ.isLoading, error: older && olderQ.error ? errMsg(olderQ.error) : null,
      }} />
  );
}

function Form({ code, options, older, onCancel, onSaved }: {
  code: FundCode;
  options: FundOptions;
  older: Parameters<typeof PartsEditor>[0]['older'];
  onCancel: () => void;
  onSaved: (message: string) => void;
}) {
  const short = fundShortName(code);
  // PartsEditor reads the shoppers' shape: this fund alone, with its own categories.
  const editorOptions: ExpenseOptions = useMemo(() => ({
    stores: options.stores,
    funds: [{ code, name: short, categories: options.categories }],
    events: options.events,
  }), [options, code, short]);

  const [storeChoice, setStoreChoice] = useState('');
  const [storeTyped, setStoreTyped] = useState('');
  const [purchasedOn, setPurchasedOn] = useState(todayIso());
  const [total, setTotal] = useState('');
  const [note, setNote] = useState('');
  const [parts, setParts] = useState<Part[]>([emptyPart()]);
  const [files, setFiles] = useState<File[]>([]);
  const [preparing, setPreparing] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [yearRefused, setYearRefused] = useState<string | null>(null);
  const headingRef = useRef<HTMLHeadingElement>(null);

  useEffect(() => { headingRef.current?.focus(); }, []);

  const totalCents = toCents(total);
  const storeOk = storeChoice !== '' && (storeChoice !== ANOTHER || storeTyped.trim() !== '');
  const addsUp = totalCents !== null && partsTotal(parts) === totalCents;
  const ready = storeOk && purchasedOn !== '' && purchasedOn <= todayIso() && totalCents !== null && totalCents > 0
    && partsReady(parts, editorOptions) && addsUp && !preparing;

  const onTotal = (v: string) => {
    // With one part, its amount follows the total until another amount is typed.
    if (parts.length === 1 && (parts[0].amount === '' || parts[0].amount === total)) setParts([{ ...parts[0], amount: v }]);
    setTotal(v);
  };

  const addFiles = async (list: FileList | null) => {
    if (!list || list.length === 0) return;
    setError(null);
    const room = MAX_FILES - files.length;
    const picked = Array.from(list).slice(0, Math.max(0, room));
    if (list.length > picked.length) setError('An expense can have at most 3 files.');
    setPreparing(true);
    try {
      const shrunk = await Promise.all(picked.map(shrinkImage));
      // Refused here rather than by the server, whose answer to an oversize upload is not readable.
      const fits = shrunk.filter((f) => f.size <= MAX_FILE_BYTES);
      if (fits.length < shrunk.length) setError(FILE_TOO_LARGE);
      setFiles((cur) => [...cur, ...fits]);
    } finally {
      setPreparing(false);
    }
  };

  const save = async (useOpenYear: boolean) => {
    setBusy(true);
    setError(null);
    try {
      const typedMatch = options.stores.find((s) => s.name.toLowerCase() === storeTyped.trim().toLowerCase());
      const data = {
        storeId: storeChoice === ANOTHER ? typedMatch?.id ?? null : Number(storeChoice),
        storeName: storeChoice === ANOTHER && !typedMatch ? storeTyped.trim() : null,
        purchasedOn,
        total: centsToAmount(totalCents ?? 0),
        note: note.trim() || null,
        useOpenYear,
        parts: parts.map((p) => ({
          fundCode: p.eventId === null ? code : null, eventId: p.eventId, categoryId: p.categoryId,
          description: p.description.trim() || null, amount: centsToAmount(toCents(p.amount) ?? 0),
        })),
      };
      const saved = await sendForm<Receipt>('POST', `/finance/${code}/expenses/fund-paid`, receiptForm(data, files));
      setYearRefused(null);
      onSaved(`Recorded ${dollars(saved?.total ?? (totalCents ?? 0) / 100)} at ${saved?.storeName ?? 'the store'} as paid from the ${short} fund.`);
    } catch (e) {
      const message = errMsg(e);
      if (isYearRefusal(message)) setYearRefused(message);
      else setError(message);
    } finally {
      setBusy(false);
    }
  };

  const picker = 'relative inline-flex min-h-[44px] cursor-pointer items-center justify-center gap-2 rounded-lg border border-gray-300 bg-white px-4 text-sm font-semibold text-gray-700 hover:bg-gray-50 focus-within:outline focus-within:outline-2 focus-within:outline-offset-2 focus-within:outline-purple-600';

  return (
    <form className={`${card} space-y-5 p-5 sm:p-6`} aria-labelledby="fund-paid-title" noValidate
      onSubmit={(e) => { e.preventDefault(); if (ready && !busy) save(false); }}>
      <div>
        <h3 id="fund-paid-title" ref={headingRef} tabIndex={-1} className="text-base font-semibold text-gray-900 focus:outline-none">
          Add an expense paid from the fund
        </h3>
        <p className="mt-0.5 text-sm text-gray-500">For something the {short} fund paid itself. Nobody is repaid; it counts as settled at once.</p>
      </div>

      <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
        <div className="min-w-0">
          <label htmlFor="fp-store" className={label}>Store</label>
          <select id="fp-store" className={`${field} mt-1`} value={storeChoice} onChange={(e) => setStoreChoice(e.target.value)}>
            <option value="" disabled>Choose…</option>
            {options.stores.map((s) => <option key={s.id} value={String(s.id)}>{s.name}</option>)}
            <option value={ANOTHER}>Another store…</option>
          </select>
        </div>
        <div className="min-w-0">
          <label htmlFor="fp-date" className={label}>Bought on</label>
          <input id="fp-date" type="date" className={`${field} mt-1`} value={purchasedOn} max={todayIso()} onChange={(e) => { setPurchasedOn(e.target.value); setYearRefused(null); }} />
        </div>
        <div className="min-w-0">
          <label htmlFor="fp-total" className={label}>Total paid</label>
          <div className="relative mt-1">
            <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-gray-500" aria-hidden="true">$</span>
            <input id="fp-total" className={`${field} pl-7 tabular-nums`} inputMode="decimal" autoComplete="off" placeholder="0.00"
              value={total} onChange={(e) => onTotal(e.target.value)} aria-invalid={total.trim() !== '' && (totalCents === null || totalCents === 0)} />
          </div>
          {total.trim() !== '' && (totalCents === null || totalCents === 0) && (
            <p className="mt-1 text-sm text-red-700">Type the total above zero, with at most two decimals.</p>
          )}
        </div>
      </div>
      {storeChoice === ANOTHER && (
        <div>
          <label htmlFor="fp-store-name" className={label}>Store name</label>
          <input id="fp-store-name" className={`${field} mt-1`} maxLength={100} value={storeTyped} onChange={(e) => setStoreTyped(e.target.value)} />
        </div>
      )}

      <div>
        <span className={label}>Receipt or bill <span className="font-normal text-gray-500">(optional, up to 3 photos or PDFs)</span></span>
        {files.length > 0 && (
          <ul className="mt-2 space-y-1">
            {files.map((f, i) => (
              <li key={`${f.name}-${i}`} className="flex items-center justify-between gap-2 rounded-lg bg-gray-50 px-3 text-sm text-gray-700">
                <span className="min-w-0 truncate">{f.name}</span>
                <button type="button" className={`${btn.quiet} min-h-[44px] px-1`} onClick={() => setFiles((cur) => cur.filter((_, j) => j !== i))}>
                  Remove<span className="sr-only"> {f.name}</span>
                </button>
              </li>
            ))}
          </ul>
        )}
        {files.length < MAX_FILES && (
          <label className={`${picker} mt-2`}>
            {files.length === 0 ? 'Choose a file' : 'Add a page'}
            <input type="file" className="sr-only" accept="image/*,application/pdf" multiple
              onChange={(e) => { addFiles(e.target.files); e.target.value = ''; }} />
          </label>
        )}
        {preparing && <p className="mt-2 text-sm text-gray-500" role="status">Preparing the photo…</p>}
      </div>

      <section aria-labelledby="fp-parts" className="space-y-3">
        <h4 id="fp-parts" className="text-sm font-semibold text-gray-900">What was it for?</h4>
        <PartsEditor options={editorOptions} total={total} parts={parts} onChange={setParts} fundCode={code} older={older} />
      </section>

      <div>
        <label htmlFor="fp-note" className={label}>Note <span className="font-normal text-gray-500">(optional)</span></label>
        <textarea id="fp-note" rows={2} maxLength={500} value={note} onChange={(e) => setNote(e.target.value)} className={`${field} mt-1 h-auto py-2`} />
      </div>

      {error && <Notice tone="error">{error}</Notice>}
      {yearRefused && (
        <Notice tone="warn">
          <p>{yearRefused}</p>
          <button type="button" className={`${btn.primary} mt-2 min-h-[44px]`} disabled={busy} onClick={() => save(true)}>
            Count it in the current open year
          </button>
        </Notice>
      )}

      <div className="flex flex-wrap justify-end gap-2">
        <button type="button" className={`${btn.secondary} min-h-[44px]`} disabled={busy} onClick={onCancel}>Cancel</button>
        <button type="submit" className={`${btn.primary} min-h-[44px]`} disabled={!ready || busy}>
          {busy ? 'Saving…' : `Record ${totalCents ? dollars(totalCents / 100) : 'the expense'} paid from the fund`}
        </button>
      </div>
    </form>
  );
}
