import { useEffect, useId, useMemo, useRef, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '../../../../api/client';
import { FundCode, useFund } from '../../../../lib/finance';
import {
  ExpenseCategory, LINE_TEXT, LINE_TONE, Line, RECEIPT_CHANGED, Receipt, centsText, centsToAmount, dollars, fileUrl, fundShort, lineFor, toCents,
  useFundOptions,
} from '../../../../lib/expenses';
import { errMsg } from '../../../../lib/webinars';
import { Avatar, CheckIcon, MinusIcon, Notice, PlusIcon, StatusPill, btn, card, dateText, field, label } from '../ui';
import { NoFile, OriginalClaim } from '../../../expenses/ReceiptView';
import ExpenseShell, { FinanceLocked, fundShortName, useRouteFund } from './ExpenseShell';

/** A receipt as one fund's treasurer sees it. `fundShare`: the sum of this fund's lines. */
type ReviewItem = { receipt: Receipt; fundShare: number; hasOtherFunds: boolean };

/** One of this fund's waiting parts while the treasurer changes it. `amount` is what was typed. */
type EditPart = { key: number; eventId: number | null; categoryId: number | null; description: string; amount: string };

const GENERAL = 'general';
const OLDER = 'older';
const cents = (n: number) => Math.round(n * 100);

const isYearRefusal = (message: string) => message.startsWith('No open ') && message.includes(' year covers ');

/** The waiting queue for a fund, on the left, and the selected receipt with its actions on the right. */
export default function ExpenseReview() {
  const code = useRouteFund();
  const fund = useFund(code ?? 'FMB');
  if (!code) return <FinanceLocked title="Finance" message="Page not found." />;
  return (
    <ExpenseShell fund={fund} title="Receipts to review" subtitle="Check each receipt against its photo, then approve it or send it back.">
      <ReviewBody fund={fund} />
    </ExpenseShell>
  );
}

function ReviewBody({ fund }: { fund: ReturnType<typeof useFund> }) {
  const code = fund.code;
  const d = fund.department;
  const qc = useQueryClient();
  const queue = useQuery<ReviewItem[]>({
    queryKey: ['finance-expense-review', code],
    queryFn: async () => (await api.get(`/finance/${code}/expenses/review`)).data,
    enabled: !!d,
    retry: false,
  });
  const categories = useQuery<ExpenseCategory[]>({
    queryKey: ['finance-expense-categories', code],
    queryFn: async () => (await api.get(`/finance/${code}/expense-categories`)).data,
    enabled: !!d,
    retry: false,
    staleTime: 60_000,
  });

  const items = queue.data ?? [];
  const [selectedId, setSelectedId] = useState<number | null>(null);
  const [done, setDone] = useState<string | null>(null);
  // "This receipt changed": the receipt is read again and shown afresh, with the message above it.
  const [changed, setChanged] = useState<string | null>(null);
  const [reload, setReload] = useState(0);
  const detailRef = useRef<HTMLDivElement>(null);
  const selected = items.find((i) => i.receipt.id === selectedId) ?? items[0] ?? null;

  const pick = (id: number) => {
    setSelectedId(id);
    setDone(null);
    setChanged(null);
    // On a phone the receipt sits under the list: bring it into view.
    if (window.matchMedia('(max-width: 1023px)').matches) {
      requestAnimationFrame(() => detailRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' }));
    }
  };

  /** After an approval or a send-back: the receipt leaves the queue and the next one is shown. */
  const finished = (id: number, message: string) => {
    const at = items.findIndex((i) => i.receipt.id === id);
    const rest = items.filter((i) => i.receipt.id !== id);
    const next = rest[Math.min(Math.max(at, 0), rest.length - 1)] ?? null;
    qc.setQueryData<ReviewItem[]>(['finance-expense-review', code], rest);
    setSelectedId(next?.receipt.id ?? null);
    setDone(message);
    setChanged(null);
    qc.invalidateQueries({ queryKey: ['finance-expense-review', code] });
    qc.invalidateQueries({ queryKey: ['finance-expense-counts', code] });
  };

  /** The receipt changed under the treasurer: read the queue again and show the receipt as it is now. */
  const reloadAfterChange = async (message: string) => {
    setDone(null);
    setChanged(message);
    await qc.invalidateQueries({ queryKey: ['finance-expense-review', code] });
    qc.invalidateQueries({ queryKey: ['finance-expense-counts', code] });
    setReload((n) => n + 1);
  };

  /** A re-split changes the receipt but keeps it in the queue. */
  const replaced = (item: ReviewItem) => {
    qc.setQueryData<ReviewItem[]>(['finance-expense-review', code], (old) =>
      (old ?? []).map((i) => (i.receipt.id === item.receipt.id ? item : i)));
  };

  if (queue.isLoading) {
    return <div className="h-64 animate-pulse rounded-2xl bg-gray-200" aria-busy="true" aria-label="Loading" />;
  }
  if (queue.error) return <Notice tone="error">{errMsg(queue.error)}</Notice>;

  return (
    <div className="space-y-4">
      {done && <Notice tone="success">{done}</Notice>}
      {changed && <Notice tone="warn">{changed}</Notice>}
      {items.length === 0 ? (
        <div className={`${card} px-6 py-14 text-center`}>
          <span className="mx-auto flex h-12 w-12 items-center justify-center rounded-full bg-emerald-50 text-emerald-700 ring-1 ring-inset ring-emerald-100">
            <CheckIcon className="h-6 w-6" />
          </span>
          <p className="mt-4 font-semibold text-gray-900">Nothing is waiting for review.</p>
          <p className="mt-1 text-sm text-gray-500">New receipts show here as soon as a shopper sends them.</p>
        </div>
      ) : (
        <div className="grid grid-cols-1 gap-5 lg:grid-cols-[minmax(0,17rem)_minmax(0,1fr)]">
          <section aria-labelledby="waiting-title">
            <h2 id="waiting-title" className="mb-2 text-[11px] font-semibold uppercase tracking-wider text-gray-500">
              Waiting · oldest first <span className="sr-only">({items.length})</span>
            </h2>
            <ul className="space-y-2">
              {items.map((i) => {
                const on = selected?.receipt.id === i.receipt.id;
                const r = i.receipt;
                return (
                  <li key={r.id}>
                    <button type="button" onClick={() => pick(r.id)} aria-current={on ? 'true' : undefined}
                      className={`flex min-h-[44px] w-full items-center gap-3 rounded-xl border p-3 text-left transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-purple-600 ${
                        on ? 'border-purple-300 bg-purple-50 ring-1 ring-inset ring-purple-200' : 'border-gray-200 bg-white hover:bg-gray-50'}`}>
                      <Avatar name={r.shopperName ?? r.storeName} />
                      <span className="min-w-0 flex-1">
                        <span className="block truncate text-sm font-semibold text-gray-900">{r.shopperName ?? 'Paid by the fund'}</span>
                        <span className="block break-words text-xs text-gray-500">{r.storeName} · {dateText(r.purchasedOn)}</span>
                      </span>
                      <span className="flex-shrink-0 text-sm font-semibold tabular-nums text-gray-900">{dollars(i.fundShare)}</span>
                    </button>
                  </li>
                );
              })}
            </ul>
          </section>

          <div ref={detailRef} className="scroll-mt-28">
            {selected && (
              <ReviewDetail key={`${selected.receipt.id}:${reload}`} item={selected} code={code}
                canReview={!!d?.canReviewExpenses} canSetup={!!d?.canSetupExpenses}
                categories={categories.data ?? []} refetchCategories={() => categories.refetch()}
                onFinished={finished} onReplaced={replaced} onChanged={reloadAfterChange} />
            )}
          </div>
        </div>
      )}
    </div>
  );
}

function partsFrom(lines: Line[]): EditPart[] {
  return lines.map((l, i) => ({
    key: i, eventId: l.eventId, categoryId: l.categoryId, description: l.description ?? '', amount: centsText(cents(l.amount)),
  }));
}

const same = (a: EditPart[], b: EditPart[]) =>
  JSON.stringify(a.map(({ key: _k, ...p }) => ({ ...p, description: p.description.trim(), amount: toCents(p.amount) })))
  === JSON.stringify(b.map(({ key: _k, ...p }) => ({ ...p, description: p.description.trim(), amount: toCents(p.amount) })));

function ReviewDetail({ item, code, canReview, canSetup, categories, refetchCategories, onFinished, onReplaced, onChanged }: {
  item: ReviewItem;
  code: FundCode;
  canReview: boolean;
  canSetup: boolean;
  categories: ExpenseCategory[];
  refetchCategories: () => Promise<{ data?: ExpenseCategory[] }>;
  onFinished: (id: number, message: string) => void;
  onReplaced: (item: ReviewItem) => void;
  onChanged: (message: string) => void;
}) {
  const r = item.receipt;
  const short = fundShortName(code);
  const qc = useQueryClient();
  const mine = r.lines.filter((l) => l.fundCode === code);
  const waiting = mine.filter((l) => l.status === 'WAITING');
  const settled = mine.filter((l) => l.status !== 'WAITING');
  const others = r.lines.filter((l) => l.fundCode !== code);
  const waitingCents = waiting.reduce((s, l) => s + cents(l.amount), 0);

  // `baseline`: the parts as the server last had them, to tell whether the treasurer changed any.
  const [baseline, setBaseline] = useState<EditPart[]>(() => partsFrom(waiting));
  const [parts, setParts] = useState<EditPart[]>(baseline);
  const [nextKey, setNextKey] = useState(baseline.length + 100);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [yearRefused, setYearRefused] = useState<string | null>(null);
  const [sendingBack, setSendingBack] = useState(false);
  const edited = !same(parts, baseline);
  // Approving less than was claimed: what to approve of each part (by its key), and why not the rest.
  const [partial, setPartial] = useState(false);
  const [approveAmt, setApproveAmt] = useState<Record<number, string>>({});
  const [declineReason, setDeclineReason] = useState('');

  // "For" offers this fund's recent events (a year of them after "An older event…"), and keeps any
  // event a part already names even when it is outside that list, so the row reads true.
  const [older, setOlder] = useState(false);
  const recent = useFundOptions(code, false, canReview);
  const olderQ = useFundOptions(code, true, canReview && older);
  const listed = (older && olderQ.data ? olderQ.data : recent.data)?.events;
  const events = useMemo(() => {
    const out = (listed ?? []).map((e) => ({ id: e.id, text: e.label + (e.cancelled ? ' (cancelled)' : '') }));
    mine.forEach((l) => {
      if (l.eventId !== null && !out.some((e) => e.id === l.eventId)) {
        out.push({ id: l.eventId, text: (l.eventLabel ?? `Event ${l.eventId}`) + (l.eventCancelled ? ' (cancelled)' : '') });
      }
    });
    return out;
  }, [listed, r]); // eslint-disable-line react-hooks/exhaustive-deps
  const eventsError = older && olderQ.error ? errMsg(olderQ.error) : recent.error ? errMsg(recent.error) : null;

  // Categories a part may use: active, never Catering or Cleaning ("Other" is allowed). A part's
  // own category stays on offer even if it has since been retired, so the row reads true.
  const usable = categories.filter((c) => c.active && (!c.system || c.other));
  const otherIds = new Set(categories.filter((c) => c.other).map((c) => c.id));
  const optionsFor = (p: EditPart) => {
    const list = [...usable];
    if (p.categoryId !== null && !list.some((c) => c.id === p.categoryId)) {
      const line = waiting.find((l) => l.categoryId === p.categoryId);
      list.push({ id: p.categoryId, name: line?.categoryName ?? 'Category', active: false, system: false, other: false, uses: 0 });
    }
    return list;
  };

  const sumCents = parts.reduce((s, p) => s + (toCents(p.amount) ?? 0), 0);
  const problems: string[] = [];
  if (parts.some((p) => { const c = toCents(p.amount); return c === null || c <= 0; })) problems.push('Give each part an amount more than zero, with at most two decimals.');
  if (parts.some((p) => p.categoryId === null)) problems.push('Choose a category for each part.');
  if (parts.some((p) => p.categoryId !== null && otherIds.has(p.categoryId) && p.description.trim() === '')) problems.push('Say what a part in Other was for.');
  const addsUp = sumCents === waitingCents;

  const set = (key: number, patch: Partial<EditPart>) => setParts((ps) => ps.map((p) => (p.key === key ? { ...p, ...patch } : p)));
  const addPart = () => { setParts((ps) => [...ps, { key: nextKey, eventId: null, categoryId: null, description: '', amount: '' }]); setNextKey((k) => k + 1); };
  const removePart = (key: number) => setParts((ps) => ps.filter((p) => p.key !== key));

  const body = (ps: EditPart[]) => ({
    parts: ps.map((p) => ({
      fundCode: code, eventId: p.eventId, categoryId: p.categoryId,
      description: p.description.trim() || null, amount: centsToAmount(toCents(p.amount) ?? 0),
    })),
  });

  /** Saves the treasurer's split. The parts shown are then the ones the server keeps. */
  const resplit = async (ps: EditPart[]) => {
    const saved: ReviewItem = (await api.put(`/finance/${code}/expenses/receipts/${r.id}/lines`, body(ps))).data;
    const now = partsFrom(saved.receipt.lines.filter((l) => l.fundCode === code && l.status === 'WAITING'));
    setBaseline(now);
    setParts(now);
    onReplaced(saved);
    return saved;
  };

  const approve = async (useOpenYear: boolean) => {
    setBusy(true);
    setError(null);
    try {
      // The waiting lines shown: after a re-split, the ones the server now keeps.
      let lineIds = waiting.map((l) => l.id);
      if (edited) {
        const saved = await resplit(parts);
        lineIds = saved.receipt.lines.filter((l) => l.fundCode === code && l.status === 'WAITING').map((l) => l.id);
      }
      // The waiting lines are in the parts' order, so the nth part is the nth line.
      const adjustments = approving
        .map((a, n) => ({ lineId: lineIds[n], approvedAmount: centsToAmount(a.approved ?? a.claimed), less: (a.approved ?? a.claimed) < a.claimed }))
        .filter((a) => a.less)
        .map(({ lineId, approvedAmount }) => ({ lineId, approvedAmount }));
      await api.post(`/finance/${code}/expenses/receipts/${r.id}/approve`, {
        useOpenYear, lineIds, adjustments, declineReason: adjustments.length > 0 ? declineReason.trim() : null,
      });
      setYearRefused(null);
      const whose = `${r.shopperName ? `${r.shopperName}'s` : 'the'} ${r.storeName} receipt`;
      onFinished(r.id, adjustments.length > 0
        ? `Approved ${dollars(approvedCents / 100)} of ${whose}. ${dollars(declinedCents / 100)} was not approved.`
        : `Approved the ${short} parts of ${whose}.`);
    } catch (e) {
      const message = errMsg(e);
      if (message === RECEIPT_CHANGED) onChanged(message);
      else if (isYearRefusal(message)) setYearRefused(message);
      else setError(message);
    } finally {
      setBusy(false);
    }
  };

  /** "Make this a category": the Other part's description becomes a category, and the part moves into it. */
  const makeCategory = async (p: EditPart) => {
    const name = p.description.trim().slice(0, 60);
    setBusy(true);
    setError(null);
    try {
      let id: number;
      try {
        id = (await api.post(`/finance/${code}/expense-categories`, { name })).data.id;
      } catch (e) {
        // Already there under that name: use it.
        const found = (await refetchCategories()).data?.find((c) => c.name.toLowerCase() === name.toLowerCase());
        if (!found) throw e;
        id = found.id;
      }
      const next = parts.map((x) => (x.key === p.key ? { ...x, categoryId: id, description: '' } : x));
      await resplit(next);
      qc.invalidateQueries({ queryKey: ['finance-expense-categories', code] });
    } catch (e) {
      setError(errMsg(e));
    } finally {
      setBusy(false);
    }
  };

  const ready = problems.length === 0 && addsUp && waiting.length > 0;

  // For each part: what was claimed and what the treasurer approves of it (all of it unless typed).
  const approving = parts.map((p) => {
    const claimed = toCents(p.amount) ?? 0;
    const typed = partial ? approveAmt[p.key] : undefined;
    const approved = typed === undefined ? claimed : toCents(typed);
    return { key: p.key, claimed, approved, ok: approved !== null && approved >= 0 && approved <= claimed };
  });
  const approvedCents = approving.reduce((s, a) => s + (a.approved ?? 0), 0);
  const declinedCents = approving.every((a) => a.ok) ? sumCents - approvedCents : 0;
  const partialOk = approving.every((a) => a.ok) && (declinedCents === 0 || declineReason.trim() !== '');
  const partLabel = (p: EditPart) =>
    `${p.eventId === null ? `${short}, general` : events.find((e) => e.id === p.eventId)?.text ?? 'Event'} · ${
      categories.find((c) => c.id === p.categoryId)?.name ?? 'Category'}`;

  return (
    <article className={`${card} overflow-hidden`} aria-label={`Receipt from ${r.storeName}`}>
      <header className="flex flex-wrap items-start justify-between gap-4 border-b border-gray-100 px-5 py-4 sm:px-6">
        <div className="flex min-w-0 items-center gap-3">
          <Avatar name={r.shopperName ?? r.storeName} size="lg" />
          <div className="min-w-0">
            <h2 className="truncate text-lg font-semibold text-gray-900">{r.shopperName ?? 'Paid by the fund'}</h2>
            <p className="text-sm text-gray-500">{r.storeName} · bought {dateText(r.purchasedOn)}</p>
            {r.noRepayment && (
              <span className="mt-1 inline-block rounded-full bg-purple-50 px-2 py-0.5 text-xs font-medium text-purple-800 ring-1 ring-inset ring-purple-200">
                The shopper's contribution, nothing to repay
              </span>
            )}
          </div>
        </div>
        <div className="text-right">
          <div className="text-[11px] font-semibold uppercase tracking-wider text-gray-500">Receipt total</div>
          <div className="text-2xl font-bold tabular-nums text-gray-900">{dollars(r.total)}</div>
        </div>
      </header>

      <div className="grid grid-cols-1 gap-6 px-5 py-5 sm:px-6 md:grid-cols-[minmax(0,12rem)_minmax(0,1fr)]">
        <FileViewer receipt={r} />

        <section aria-labelledby={`for-${r.id}`} className="min-w-0">
          <h3 id={`for-${r.id}`} className="mb-3 text-[11px] font-semibold uppercase tracking-wider text-gray-500">What it was for</h3>
          <div className="space-y-3">
            {canReview ? parts.map((p, n) => (
              <PartRow key={p.key} part={p} index={n} code={code} events={events} categories={optionsFor(p)} otherIds={otherIds}
                loadingOlder={older && olderQ.isLoading} onOlder={() => setOlder(true)}
                canRemove={parts.length > 1} canMakeCategory={canSetup && !busy && ready}
                onChange={(patch) => set(p.key, patch)} onRemove={() => removePart(p.key)} onMakeCategory={() => makeCategory(p)} />
            )) : waiting.map((l) => <ReadOnlyLine key={l.id} line={l} />)}

            {settled.map((l) => <ReadOnlyLine key={l.id} line={l} />)}

            {others.map((l) => (
              <div key={l.id} className="rounded-xl border border-dashed border-gray-300 bg-gray-50 p-3 text-sm text-gray-500">
                <div className="flex items-start justify-between gap-3">
                  <div className="min-w-0">
                    <div className="font-medium">{lineFor(l)}</div>
                    <div>{l.categoryName ?? 'Category'}{l.description ? ` · ${l.description}` : ''}</div>
                  </div>
                  <div className="flex-shrink-0 tabular-nums">{dollars(l.amount)}</div>
                </div>
                <p className="mt-1 text-xs">The {fundShort(l.fundCode, l.fundName)} treasurer reviews and repays this part.</p>
              </div>
            ))}

            {canReview && waiting.length > 0 && (
              <button type="button" onClick={addPart} className={`${btn.secondary} min-h-[44px] w-full`}>
                <PlusIcon /> Split off another {short} part
              </button>
            )}

            {canReview && waiting.length > 0 && (
              addsUp
                ? <p className="flex items-center gap-1.5 text-sm font-medium text-emerald-700" role="status">
                    <CheckIcon className="h-4 w-4" /> The {short} parts add up to its share, {dollars(waitingCents / 100)}.
                  </p>
                : <p className="text-sm font-medium text-amber-700" role="status">
                    The {short} parts come to {dollars(sumCents / 100)}. They must add up to {dollars(waitingCents / 100)}.
                  </p>
            )}
            {canReview && problems.map((m) => <p key={m} className="text-sm text-amber-700">{m}</p>)}
            {canReview && eventsError && <p className="text-sm text-red-700" role="alert">{eventsError}</p>}

            {canReview && waiting.length > 0 && ready && (partial ? (
              <fieldset className="rounded-xl border border-amber-200 bg-amber-50 p-3">
                <legend className="px-1 text-sm font-semibold text-amber-900">Approve a different amount</legend>
                <p className="text-sm text-amber-900">Type what you approve of each part. The rest is not approved and is never repaid.</p>
                <div className="mt-3 space-y-3">
                  {parts.map((p, n) => (
                    <div key={p.key} className="flex flex-wrap items-end justify-between gap-2">
                      <label htmlFor={`ap-${r.id}-${p.key}`} className="min-w-0 flex-1 text-sm text-gray-800">
                        <span className="block break-words font-medium">{partLabel(p)}</span>
                        <span className="text-gray-600">Claimed {dollars(approving[n].claimed / 100)}</span>
                      </label>
                      <div className="relative w-32 flex-shrink-0">
                        <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-gray-400" aria-hidden="true">$</span>
                        <input id={`ap-${r.id}-${p.key}`} inputMode="decimal" autoComplete="off" className={`${field} pl-7 text-right tabular-nums`}
                          value={approveAmt[p.key] ?? p.amount} aria-invalid={!approving[n].ok}
                          onChange={(e) => setApproveAmt((cur) => ({ ...cur, [p.key]: e.target.value }))} />
                      </div>
                    </div>
                  ))}
                </div>
                {!approving.every((a) => a.ok) && (
                  <p className="mt-2 text-sm font-medium text-red-700" role="alert">Approve from $0 up to what was claimed for each part.</p>
                )}
                {declinedCents > 0 && (
                  <div className="mt-3">
                    <label htmlFor={`ap-why-${r.id}`} className={label}>Why is {dollars(declinedCents / 100)} not approved?</label>
                    <textarea id={`ap-why-${r.id}`} rows={2} maxLength={300} value={declineReason} onChange={(e) => setDeclineReason(e.target.value)}
                      placeholder="The shopper will see this"
                      className="mt-1 w-full rounded-xl border border-gray-300 bg-white px-3 py-2 text-base text-gray-900 placeholder:text-gray-400 focus:border-purple-500 focus:outline-none focus:ring-2 focus:ring-purple-100" />
                  </div>
                )}
                <button type="button" className={`${btn.quiet} mt-2 min-h-[44px]`} onClick={() => { setPartial(false); setApproveAmt({}); }}>
                  Approve it all instead
                </button>
              </fieldset>
            ) : (
              <button type="button" className={`${btn.quiet} min-h-[44px]`} onClick={() => setPartial(true)}>
                Approve a different amount
              </button>
            ))}

            {r.shopperClaim && <OriginalClaim claim={r.shopperClaim} name={r.shopperName} />}

            {r.note && (
              <div className="rounded-xl bg-gray-100 px-3 py-2 text-sm text-gray-700">
                <span className="font-medium">Note from the shopper:</span> <span className="break-words">{r.note}</span>
              </div>
            )}
          </div>
        </section>
      </div>

      {(error || yearRefused) && (
        <div className="space-y-2 px-5 pb-4 sm:px-6">
          {error && <Notice tone="error">{error}</Notice>}
          {yearRefused && (
            <Notice tone="warn">
              <p>{yearRefused}</p>
              <button type="button" className={`${btn.primary} mt-2 min-h-[44px]`} disabled={busy} onClick={() => approve(true)}>
                Count it in the current open year
              </button>
            </Notice>
          )}
        </div>
      )}

      {canReview ? (
        <footer className="flex flex-wrap items-center justify-between gap-3 border-t border-gray-100 bg-gray-50/70 px-5 py-4 sm:px-6">
          <button type="button" className={`${btn.secondary} min-h-[44px] text-red-700`} disabled={busy || waiting.length === 0}
            onClick={() => setSendingBack(true)}>
            Send back with a reason
          </button>
          <div className="flex flex-wrap items-center justify-end gap-3">
            <span className="text-xs text-gray-500">Approving moves you to the next receipt.</span>
            <button type="button" className={`${btn.primary} min-h-[44px]`} disabled={busy || !ready || !partialOk} onClick={() => approve(false)}>
              {busy ? 'Saving…' : declinedCents > 0
                ? `Approve ${dollars(approvedCents / 100)} · not approving ${dollars(declinedCents / 100)}`
                : `Approve ${short} parts · ${dollars(waitingCents / 100)}`}
            </button>
          </div>
        </footer>
      ) : (
        <footer className="border-t border-gray-100 bg-gray-50/70 px-5 py-4 text-sm text-gray-500 sm:px-6">
          Only the {short} treasurer can approve or send back receipts.
        </footer>
      )}

      {sendingBack && (
        <SendBackDialog code={code} receipt={r} short={short} lineIds={waiting.map((l) => l.id)}
          onChanged={(message) => { setSendingBack(false); onChanged(message); }}
          onClose={() => setSendingBack(false)}
          onSent={() => { setSendingBack(false); onFinished(r.id, `Sent the ${r.storeName} receipt back to ${r.shopperName ?? 'the shopper'}.`); }} />
      )}
    </article>
  );
}

function ReadOnlyLine({ line: l }: { line: Line }) {
  return (
    <div className="rounded-xl border border-gray-200 p-3 text-sm">
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0">
          <div className="font-medium text-gray-900">{lineFor(l)}</div>
          <div className="text-gray-500">{l.categoryName ?? 'Category'}{l.description ? ` · ${l.description}` : ''}</div>
        </div>
        <div className="flex-shrink-0 text-right">
          <div className="tabular-nums font-medium text-gray-900">{dollars(l.amount)}</div>
          <div className="mt-1"><StatusPill tone={LINE_TONE[l.status]}>{LINE_TEXT[l.status]}</StatusPill></div>
        </div>
      </div>
    </div>
  );
}

function PartRow({ part: p, index, code, events, categories, otherIds, loadingOlder, onOlder, canRemove, canMakeCategory, onChange, onRemove, onMakeCategory }: {
  part: EditPart; index: number; code: FundCode; events: { id: number; text: string }[]; categories: ExpenseCategory[];
  otherIds: Set<number>; loadingOlder: boolean; onOlder: () => void; canRemove: boolean; canMakeCategory: boolean;
  onChange: (patch: Partial<EditPart>) => void; onRemove: () => void; onMakeCategory: () => void;
}) {
  const id = useId();
  const short = fundShortName(code);
  const isOther = p.categoryId !== null && otherIds.has(p.categoryId);
  return (
    <fieldset className="rounded-xl border border-gray-200 p-3">
      <legend className="sr-only">{short} part {index + 1}</legend>
      <div className="grid grid-cols-[minmax(0,1fr)_7rem] gap-3 sm:grid-cols-[minmax(0,1fr)_9rem]">
        <div className="col-span-2 min-w-0">
          <label className={label} htmlFor={`${id}-for`}>For</label>
          <select id={`${id}-for`} className={`${field} mt-1`} value={p.eventId === null ? GENERAL : `e:${p.eventId}`}
            onChange={(e) => {
              const v = e.target.value;
              if (v === OLDER) onOlder();
              else onChange({ eventId: v === GENERAL ? null : Number(v.slice(2)) });
            }}>
            {events.map((ev) => <option key={ev.id} value={`e:${ev.id}`}>{ev.text}</option>)}
            <option value={GENERAL}>{short}, general (no event)</option>
            <option value={OLDER}>{loadingOlder ? 'Loading older events…' : 'An older event…'}</option>
          </select>
        </div>
        <div className="min-w-0">
          <label className={label} htmlFor={`${id}-cat`}>Category</label>
          <select id={`${id}-cat`} className={`${field} mt-1`} value={p.categoryId ?? ''}
            onChange={(e) => onChange({ categoryId: e.target.value === '' ? null : Number(e.target.value) })}>
            {p.categoryId === null && <option value="">Choose…</option>}
            {categories.map((c) => <option key={c.id} value={c.id}>{c.name}</option>)}
          </select>
        </div>
        <div>
          <label className={label} htmlFor={`${id}-amount`}>Amount</label>
          <div className="relative mt-1">
            <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-gray-400">$</span>
            <input id={`${id}-amount`} className={`${field} pl-7 text-right tabular-nums`} inputMode="decimal" value={p.amount}
              onChange={(e) => onChange({ amount: e.target.value })} />
          </div>
        </div>
      </div>
      {(isOther || p.description !== '') && (
        <div className="mt-3">
          <label className={label} htmlFor={`${id}-desc`}>What it was for{isOther ? '' : <span className="font-normal text-gray-400"> (optional)</span>}</label>
          <input id={`${id}-desc`} className={`${field} mt-1`} maxLength={200} value={p.description}
            onChange={(e) => onChange({ description: e.target.value })} />
        </div>
      )}
      {(canRemove || (isOther && p.description.trim() !== '')) && (
        <div className="mt-2 flex flex-wrap items-center justify-between gap-2">
          {isOther && p.description.trim() !== '' ? (
            <button type="button" className={`${btn.quiet} min-h-[44px] px-1`} disabled={!canMakeCategory} onClick={onMakeCategory}
              title={canMakeCategory ? undefined : 'Make the parts add up first'}>
              Make this a category
            </button>
          ) : <span />}
          {canRemove && (
            <button type="button" className={`${btn.quiet} inline-flex min-h-[44px] items-center gap-1 px-1 text-red-700 hover:text-red-800`} onClick={onRemove}>
              <MinusIcon /> Remove this part
            </button>
          )}
        </div>
      )}
    </fieldset>
  );
}

/** The receipt's photo shown inline, or a link to its PDF, with a way to open it full size. */
function FileViewer({ receipt: r }: { receipt: Receipt }) {
  const [at, setAt] = useState(0);
  useEffect(() => setAt(0), [r.id]);
  const f = r.files[at] ?? null;
  if (!f) return <NoFile reason={r.noFileReason} />;
  const pdf = f.contentType === 'application/pdf';
  return (
    <section aria-label="Receipt photo" className="min-w-0">
      {r.files.length > 1 && (
        <div className="mb-2 flex flex-wrap gap-2" role="group" aria-label="Files">
          {r.files.map((x, i) => (
            <button key={x.id} type="button" aria-pressed={i === at} onClick={() => setAt(i)}
              className={`min-h-[44px] rounded-lg px-3 text-sm font-medium ${i === at ? 'bg-purple-100 text-purple-800' : 'bg-gray-100 text-gray-700 hover:bg-gray-200'}`}>
              {x.contentType === 'application/pdf' ? 'PDF' : 'Photo'} {i + 1}
            </button>
          ))}
        </div>
      )}
      {pdf ? (
        <a href={fileUrl(f.id)} target="_blank" rel="noreferrer"
          className="flex min-h-[12rem] flex-col items-center justify-center rounded-xl border border-gray-200 bg-gray-50 text-sm font-medium text-purple-700 hover:underline">
          Open the PDF<span className="sr-only"> (opens in a new tab)</span>
        </a>
      ) : (
        <a href={fileUrl(f.id)} target="_blank" rel="noreferrer" className="block">
          <img src={fileUrl(f.id)} alt={`Receipt from ${r.storeName}`} className="max-h-[28rem] w-full rounded-xl border border-gray-200 bg-gray-50 object-contain" />
        </a>
      )}
      <a href={fileUrl(f.id)} target="_blank" rel="noreferrer"
        className="mt-2 inline-flex min-h-[44px] items-center text-sm font-medium text-purple-700 hover:underline focus-visible:outline focus-visible:outline-2 focus-visible:outline-purple-600">
        {pdf ? 'Open the PDF full size' : 'Open the photo full size'}<span className="sr-only"> (opens in a new tab)</span>
      </a>
    </section>
  );
}

function SendBackDialog({ code, receipt: r, short, lineIds, onClose, onSent, onChanged }: {
  code: FundCode; receipt: Receipt; short: string; lineIds: number[]; onClose: () => void; onSent: () => void;
  onChanged: (message: string) => void;
}) {
  const [reason, setReason] = useState('');
  const [wrongShare, setWrongShare] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape' && !busy) onClose(); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [busy, onClose]);

  const send = async () => {
    setBusy(true);
    setError(null);
    try {
      await api.post(`/finance/${code}/expenses/receipts/${r.id}/send-back`, { reason: reason.trim(), wrongShare, lineIds });
      onSent();
    } catch (e) {
      const message = errMsg(e);
      if (message === RECEIPT_CHANGED) { onChanged(message); return; }
      setError(message);
      setBusy(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-gray-900/50 p-4 backdrop-blur-sm" role="dialog" aria-modal="true" aria-labelledby="send-back-title">
      <form className="w-full max-w-md rounded-2xl bg-white p-6 shadow-xl" onSubmit={(e) => { e.preventDefault(); if (reason.trim() && !busy) send(); }}>
        <h2 id="send-back-title" className="text-lg font-semibold text-gray-900">Send back to {r.shopperName ?? 'the shopper'}</h2>
        <p className="mt-1 text-sm text-gray-600">The {short} parts of the {r.storeName} receipt go back with your reason, so they can fix them.</p>
        <label className={`${label} mt-4`} htmlFor="send-back-reason">Reason</label>
        <textarea id="send-back-reason" autoFocus rows={3} maxLength={300} value={reason} onChange={(e) => setReason(e.target.value)}
          className="mt-1.5 w-full rounded-xl border border-gray-300 px-3 py-2 text-base text-gray-900 focus:border-purple-500 focus:outline-none focus:ring-2 focus:ring-purple-100" />
        <label className="mt-3 flex min-h-[44px] items-start gap-3 text-sm text-gray-700">
          <input type="checkbox" className="mt-0.5 h-5 w-5 rounded border-gray-300 text-purple-700" checked={wrongShare} onChange={(e) => setWrongShare(e.target.checked)} />
          <span>The amount for this fund is wrong, send the whole receipt back</span>
        </label>
        {error && <div className="mt-3"><Notice tone="error">{error}</Notice></div>}
        <div className="mt-6 flex justify-end gap-2">
          <button type="button" onClick={onClose} disabled={busy} className={`${btn.secondary} min-h-[44px]`}>Cancel</button>
          <button type="submit" disabled={busy || reason.trim() === ''} className={`${btn.danger} min-h-[44px]`}>{busy ? 'Sending…' : 'Send back'}</button>
        </div>
      </form>
    </div>
  );
}
