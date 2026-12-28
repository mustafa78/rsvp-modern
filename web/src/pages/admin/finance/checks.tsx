import { Fragment, useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { api } from '../../../api/client';
import { CheckStatus, PostDatedCheck, addMonths, checkFor, daysBetween, money, todayIso } from '../../../lib/finance';
import { errMsg } from '../../../lib/webinars';
import { PayTarget } from './payments';
import { Notice, PlusIcon, StatusPill, btn, dateText, field, label, table } from './ui';

const clean = (v: string) => v.replace(/[^0-9.]/g, '');

export const CHECK_STATUS_TEXT: Record<CheckStatus, string> = { HELD: 'Held', DEPOSITED: 'Deposited', RETURNED: 'Returned', CANCELLED: 'Cancelled' };
export const CHECK_STATUS_TONE = { HELD: 'purple', DEPOSITED: 'green', RETURNED: 'red', CANCELLED: 'gray' } as const;

/** A held check whose date is today or earlier can go to the bank. */
export const isReady = (c: PostDatedCheck, today: string) => c.status === 'HELD' && c.checkDate <= today;

/** "Today", "3 days ago", "in 5 days": where a check's date sits against today. */
export function whenText(checkDate: string, today: string): string {
  const days = daysBetween(today, checkDate);
  if (days === 0) return 'Today';
  if (days === -1) return 'Yesterday';
  if (days === 1) return 'Tomorrow';
  return days < 0 ? `${-days} days ago` : `in ${days} days`;
}

/** Everything that shows a check, a balance or the reminder count is refreshed after a change. */
export function useChecksRefresh(yearId: number | undefined) {
  const qc = useQueryClient();
  return () => {
    for (const key of ['finance-checks', 'finance-families', 'finance-account', 'finance-summary', 'finance-reminders', 'finance-contributions']) {
      qc.invalidateQueries({ queryKey: [key, yearId] });
    }
    qc.invalidateQueries({ queryKey: ['finance-checks-due'] });
  };
}

type Line = { checkDate: string; checkNumber: string; amount: string };
const BLANK: Line = { checkDate: '', checkNumber: '', amount: '' };

/** The next check in a run: a month later, the next number, the same amount. */
function following(last: Line): Line {
  return {
    checkDate: last.checkDate ? addMonths(last.checkDate, 1) : '',
    checkNumber: /^\d+$/.test(last.checkNumber) ? String(Number(last.checkNumber) + 1).padStart(last.checkNumber.length, '0') : '',
    amount: last.amount,
  };
}

/**
 * Records the post-dated checks one family has handed over. A family that gives one check a month
 * is quick to enter: "Add another check" fills in the next month, the next number and the same amount.
 */
export function CheckForm({ yearId, personId, targets, onSaved, onCancel }: {
  yearId: number; personId: number; targets: PayTarget[]; onSaved: (count: number, total: number) => void; onCancel?: () => void;
}) {
  const [targetKey, setTargetKey] = useState((targets.find((t) => t.balance > 0) ?? targets[0])?.key ?? '');
  const [lines, setLines] = useState<Line[]>([BLANK]);
  const [note, setNote] = useState('');
  const [error, setError] = useState<string | null>(null);

  const target = targets.find((t) => t.key === targetKey) ?? targets[0];
  const total = lines.reduce((sum, l) => sum + (Number(l.amount) || 0), 0);
  const valid = !!target && lines.every((l) => l.checkDate && Number(l.amount) > 0);
  const set = (i: number, patch: Partial<Line>) => setLines(lines.map((l, at) => (at === i ? { ...l, ...patch } : l)));

  const save = useMutation({
    mutationFn: async () => api.post(`/finance/FMB/years/${yearId}/checks`, {
      personId, kind: target.kind, contributionId: target.contributionId, note,
      checks: lines.map((l) => ({ checkDate: l.checkDate, checkNumber: l.checkNumber.trim(), amount: Number(l.amount) })),
    }),
    onSuccess: () => { const count = lines.length; setLines([BLANK]); setNote(''); setError(null); onSaved(count, total); },
    onError: (e) => setError(errMsg(e)),
  });

  return (
    <form className="space-y-5" onSubmit={(e) => { e.preventDefault(); if (valid) save.mutate(); }}>
      {error && <Notice tone="error">{error}</Notice>}

      {targets.length > 1 && (
        <div className="max-w-sm">
          <label className={label} htmlFor="check-for">These checks are for</label>
          <select id="check-for" className={`${field} mt-1.5`} value={target?.key ?? ''} onChange={(e) => setTargetKey(e.target.value)}>
            {targets.map((t) => (
              <option key={t.key} value={t.key}>{t.label}{t.balance > 0 ? ` (balance ${money(t.balance)})` : ''}</option>
            ))}
          </select>
        </div>
      )}

      <div className="overflow-hidden rounded-xl border border-gray-200">
        <div className="hidden grid-cols-[minmax(0,1fr)_minmax(0,1fr)_9rem_2.5rem] gap-3 border-b border-gray-100 bg-gray-50/80 px-4 py-2 text-[11px] font-semibold uppercase tracking-wider text-gray-500 sm:grid">
          <span>Date on the check</span><span>Check number</span><span className="text-right">Amount</span><span />
        </div>
        {lines.map((l, i) => (
          <div key={i} className={`grid grid-cols-2 items-center gap-3 px-4 py-3 sm:grid-cols-[minmax(0,1fr)_minmax(0,1fr)_9rem_2.5rem] ${i > 0 ? 'border-t border-gray-100' : ''}`}>
            <input type="date" className={field} aria-label={`Date on check ${i + 1}`} value={l.checkDate} onChange={(e) => set(i, { checkDate: e.target.value })} />
            <input className={`${field} tabular-nums`} aria-label={`Number of check ${i + 1}`} placeholder="Check number" maxLength={50} inputMode="numeric"
              value={l.checkNumber} onChange={(e) => set(i, { checkNumber: e.target.value })} />
            <div className="relative">
              <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-gray-400">$</span>
              <input className={`${field} pl-7 text-right font-semibold tabular-nums`} aria-label={`Amount of check ${i + 1}`} inputMode="decimal" placeholder="0"
                value={l.amount} onChange={(e) => set(i, { amount: clean(e.target.value) })} />
            </div>
            <button type="button" className="justify-self-end rounded-lg p-2 text-gray-400 hover:bg-gray-100 hover:text-gray-700 disabled:invisible"
              disabled={lines.length === 1} aria-label={`Remove check ${i + 1}`} title="Remove this check"
              onClick={() => setLines(lines.filter((_, at) => at !== i))}>
              <svg className="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" aria-hidden="true"><path d="M6 6l12 12M18 6 6 18" /></svg>
            </button>
          </div>
        ))}
        <div className="border-t border-gray-100 bg-gray-50/60 px-4 py-2.5">
          <button type="button" className={`${btn.quiet} inline-flex items-center gap-1.5`} disabled={lines.length >= 24}
            onClick={() => setLines([...lines, following(lines[lines.length - 1])])}>
            <PlusIcon /> Add another check
          </button>
          <span className="ml-3 text-xs text-gray-500">Fills in the next month, the next number and the same amount.</span>
        </div>
      </div>

      <div>
        <label className={label} htmlFor="check-note">Note <span className="font-normal text-gray-400">(optional)</span></label>
        <input id="check-note" className={`${field} mt-1.5`} value={note} maxLength={500} onChange={(e) => setNote(e.target.value)} />
      </div>

      {target && target.balance > 0 && total > target.balance && (
        <Notice tone="warn">These checks add up to more than the balance of {money(target.balance)}. They can still be saved.</Notice>
      )}

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="text-sm text-gray-600">
          {lines.length} {lines.length === 1 ? 'check' : 'checks'} <span className="ml-1 text-lg font-semibold tabular-nums text-gray-900">{money(total)}</span>
        </div>
        <div className="flex gap-2">
          {onCancel && <button type="button" className={btn.secondary} onClick={onCancel}>Cancel</button>}
          <button type="submit" className={btn.primary} disabled={!valid || save.isPending}>
            {save.isPending ? 'Saving…' : lines.length === 1 ? 'Save check' : `Save ${lines.length} checks`}
          </button>
        </div>
      </div>
      <p className="text-xs text-gray-500">A held check is not counted as received. The balance goes down when the check is marked as deposited.</p>
    </form>
  );
}

type Asking = { id: number; what: 'cancel' | 'return' } | null;

/**
 * A list of checks with what can be done to each. A check that is ready has "Mark deposited"; one
 * still held can be cancelled; a deposited one can be marked as returned, or put back if it was
 * pressed by mistake. With "picked", ready checks get a tick box so several can go in one bank run.
 */
export function CheckTable({ checks, yearId, canAct, showFamily = true, picked, onPick, emptyText }: {
  checks: PostDatedCheck[]; yearId: number | undefined; canAct: boolean; showFamily?: boolean;
  picked?: Set<number>; onPick?: (next: Set<number>) => void; emptyText: string;
}) {
  const today = todayIso();
  const refresh = useChecksRefresh(yearId);
  const [asking, setAsking] = useState<Asking>(null);
  const [reason, setReason] = useState('');
  const [error, setError] = useState<{ id: number; text: string } | null>(null);

  const act = useMutation({
    mutationFn: async ({ id, what }: { id: number; what: 'deposit' | 'reopen' | 'cancel' | 'return' }) => {
      if (what === 'deposit') return api.post('/finance/FMB/checks/deposit', { ids: [id], depositedOn: today });
      if (what === 'reopen') return api.post(`/finance/FMB/checks/${id}/reopen`, {});
      return api.post(`/finance/FMB/checks/${id}/${what}`, { reason: reason.trim() });
    },
    onSuccess: () => { setAsking(null); setReason(''); setError(null); refresh(); },
    onError: (e, v) => setError({ id: v.id, text: errMsg(e) }),
  });

  if (checks.length === 0) return <p className="px-5 py-8 text-center text-sm text-gray-500">{emptyText}</p>;

  const pickable = !!picked && !!onPick && canAct;
  const ready = checks.filter((c) => isReady(c, today));
  const allPicked = pickable && ready.length > 0 && ready.every((c) => picked!.has(c.id));
  const toggle = (id: number) => {
    const next = new Set(picked);
    if (next.has(id)) next.delete(id); else next.add(id);
    onPick!(next);
  };
  const columns = 5 + (showFamily ? 1 : 0) + (pickable ? 1 : 0) + (canAct ? 1 : 0);
  const q = yearId ? `?year=${yearId}` : '';

  return (
    <div className="relative overflow-x-auto">
      <table className="min-w-full text-sm">
        <thead className={table.head}>
          <tr>
            {pickable && (
              <th className="w-10 px-4 py-3">
                <input type="checkbox" className="h-4 w-4 rounded border-gray-300 text-purple-700 focus:ring-purple-500" aria-label="Select every check in this list"
                  checked={allPicked} onChange={() => onPick!(allPicked ? new Set() : new Set(ready.map((c) => c.id)))} />
              </th>
            )}
            <th className={table.th}>Check date</th>
            {showFamily && <th className={table.th}>Family</th>}
            <th className={table.th}>Check no.</th>
            <th className={table.th}>For</th>
            <th className={`${table.th} text-right`}>Amount</th>
            <th className={table.th}>Status</th>
            {canAct && <th className={`${table.th} text-right`}><span className="sr-only">Actions</span></th>}
          </tr>
        </thead>
        <tbody className={table.body}>
          {checks.map((c) => {
            const isReadyNow = isReady(c, today);
            const overdue = isReadyNow && c.checkDate < today;
            const finished = c.status === 'RETURNED' || c.status === 'CANCELLED';
            return (
              <Fragment key={c.id}>
                <tr className={finished ? 'bg-gray-50/60 text-gray-400' : table.row}>
                  {pickable && (
                    <td className="px-4 py-3">
                      {isReadyNow && (
                        <input type="checkbox" className="h-4 w-4 rounded border-gray-300 text-purple-700 focus:ring-purple-500"
                          aria-label={`Select the check of ${money(c.amount)} from ${c.name}`} checked={picked!.has(c.id)} onChange={() => toggle(c.id)} />
                      )}
                    </td>
                  )}
                  <td className={`${table.td} whitespace-nowrap`}>
                    <div className={`font-medium tabular-nums ${finished ? '' : 'text-gray-900'}`}>{dateText(c.checkDate)}</div>
                    {c.status === 'HELD' && (
                      <div className={`text-xs ${overdue ? 'font-medium text-amber-700' : isReadyNow ? 'font-medium text-emerald-700' : 'text-gray-500'}`}>{whenText(c.checkDate, today)}</div>
                    )}
                  </td>
                  {showFamily && (
                    <td className={`${table.td} min-w-[12rem]`}>
                      <Link to={`/admin/finance/fmb/family/${c.personId}${q}`} className={`font-medium hover:text-purple-800 hover:underline ${finished ? '' : 'text-gray-900'}`}>{c.name}</Link>
                      <div className="text-xs tabular-nums text-gray-500">ITS {c.itsNumber}</div>
                    </td>
                  )}
                  <td className={`${table.td} whitespace-nowrap tabular-nums`}>{c.checkNumber ? `#${c.checkNumber}` : <span className="text-gray-400">–</span>}</td>
                  <td className={`${table.td} whitespace-nowrap`}>{checkFor(c)}</td>
                  <td className={`${table.td} text-right tabular-nums ${finished ? 'line-through' : 'font-semibold text-gray-900'}`}>{money(c.amount)}</td>
                  <td className={`${table.td} min-w-[10rem] max-w-[18rem]`}>
                    <StatusPill tone={isReadyNow ? 'amber' : CHECK_STATUS_TONE[c.status]}>{isReadyNow ? 'Ready to deposit' : CHECK_STATUS_TEXT[c.status]}</StatusPill>
                    {c.status === 'DEPOSITED' && c.depositedOn && <div className="mt-0.5 text-xs text-gray-500">on {dateText(c.depositedOn)}</div>}
                    {finished && c.closeReason && <div className="mt-0.5 text-xs">{c.closeReason}</div>}
                    {!finished && c.note && <div className="mt-0.5 truncate text-xs text-gray-500" title={c.note}>{c.note}</div>}
                  </td>
                  {canAct && (
                    <td className="whitespace-nowrap px-4 py-2 text-right">
                      <div className="flex items-center justify-end gap-3">
                        {isReadyNow && (
                          <button type="button" className={`${btn.primary} px-3 py-1.5`} disabled={act.isPending} onClick={() => act.mutate({ id: c.id, what: 'deposit' })}>
                            Mark deposited
                          </button>
                        )}
                        {c.status === 'HELD' && (
                          <button type="button" className={btn.quiet} onClick={() => { setAsking(asking?.id === c.id ? null : { id: c.id, what: 'cancel' }); setReason(''); setError(null); }}>
                            Cancel check
                          </button>
                        )}
                        {c.status === 'DEPOSITED' && (
                          <>
                            <button type="button" className={btn.quiet} title="Put this check back as held, if it was marked by mistake" disabled={act.isPending}
                              onClick={() => act.mutate({ id: c.id, what: 'reopen' })}>
                              Undo
                            </button>
                            <button type="button" className={btn.quiet} onClick={() => { setAsking(asking?.id === c.id ? null : { id: c.id, what: 'return' }); setReason(''); setError(null); }}>
                              Returned by bank
                            </button>
                          </>
                        )}
                      </div>
                    </td>
                  )}
                </tr>
                {error?.id === c.id && asking?.id !== c.id && (
                  <tr className="bg-red-50/50"><td colSpan={columns} className="px-4 py-2 text-sm text-red-700" role="alert">{error.text}</td></tr>
                )}
                {asking?.id === c.id && (
                  <tr className="bg-red-50/50">
                    <td colSpan={columns} className="px-4 py-3">
                      <form className="flex flex-wrap items-end gap-3"
                        onSubmit={(e) => { e.preventDefault(); if (asking.what === 'return' || reason.trim()) act.mutate({ id: c.id, what: asking.what }); }}>
                        <div className="min-w-[14rem] flex-1">
                          <label className={label} htmlFor={`check-reason-${c.id}`}>
                            {asking.what === 'cancel' ? 'Why is this check being cancelled?' : <>What did the bank say? <span className="font-normal text-gray-400">(optional)</span></>}
                          </label>
                          <input id={`check-reason-${c.id}`} className={`${field} mt-1.5`} value={reason} maxLength={200} autoFocus
                            onChange={(e) => setReason(e.target.value)}
                            placeholder={asking.what === 'cancel' ? 'e.g. Handed back, paid by Zelle instead' : 'e.g. Insufficient funds'} />
                        </div>
                        <button type="button" className={btn.secondary} onClick={() => setAsking(null)}>Keep as it is</button>
                        <button type="submit" className={btn.danger} disabled={(asking.what === 'cancel' && !reason.trim()) || act.isPending}>
                          {asking.what === 'cancel' ? 'Cancel check' : 'Mark as returned'}
                        </button>
                      </form>
                      {error?.id === c.id && <p className="mt-2 text-sm text-red-700" role="alert">{error.text}</p>}
                      <p className="mt-2 text-xs text-gray-500">
                        {asking.what === 'cancel'
                          ? 'A cancelled check stays in the list but is no longer waiting to be deposited.'
                          : 'The payment made from this check will no longer count, so the balance is due again.'}
                      </p>
                    </td>
                  </tr>
                )}
              </Fragment>
            );
          })}
        </tbody>
      </table>
    </div>
  );
}
