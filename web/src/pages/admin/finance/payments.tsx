import { Fragment, useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { api } from '../../../api/client';
import { BanIcon, iconAction } from '../../../components/ActionIcons';
import { METHOD_TEXT, Payment, PaymentLine, PaymentMethod, money, paymentFor, todayIso } from '../../../lib/finance';
import { errMsg } from '../../../lib/webinars';
import { Notice, Segmented, StatusPill, btn, dateText, field, label, table } from './ui';

/** Something a payment can go towards: takhmeen, Zabihat, or one Fateha thaali or hoob entry. */
export type PayTarget = { key: string; kind: PaymentLine['kind']; contributionId?: number; label: string; balance: number };

const clean = (v: string) => v.replace(/[^0-9.]/g, '');

/**
 * The treasurer's form for one check, transfer or cash payment. One payment can be split over
 * several targets (for example takhmeen and Zabihat on the same check).
 */
export function PaymentForm({ yearId, personId, targets, onSaved, onCancel }: {
  yearId: number; personId?: number; targets: PayTarget[]; onSaved: (total: number) => void; onCancel?: () => void;
}) {
  const [paidOn, setPaidOn] = useState(todayIso());
  const [method, setMethod] = useState<PaymentMethod>('CHECK');
  const [reference, setReference] = useState('');
  const [note, setNote] = useState('');
  const [amounts, setAmounts] = useState<Record<string, string>>({});
  const [error, setError] = useState<string | null>(null);

  const lines = targets
    .map((t) => ({ target: t, amount: Number(amounts[t.key] ?? '') }))
    .filter((l) => Number.isFinite(l.amount) && l.amount > 0);
  const total = lines.reduce((sum, l) => sum + l.amount, 0);

  const save = useMutation({
    mutationFn: async () => api.post(`/finance/FMB/years/${yearId}/payments`, {
      personId, paidOn, method, reference, note,
      lines: lines.map((l) => ({ kind: l.target.kind, contributionId: l.target.contributionId, amount: l.amount })),
    }),
    onSuccess: () => { setAmounts({}); setReference(''); setNote(''); setError(null); onSaved(total); },
    onError: (e) => setError(errMsg(e)),
  });

  return (
    <form className="space-y-5" onSubmit={(e) => { e.preventDefault(); if (lines.length > 0 && paidOn) save.mutate(); }}>
      {error && <Notice tone="error">{error}</Notice>}

      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-[11rem_auto_minmax(0,1fr)]">
        <div>
          <label className={label} htmlFor="pay-date">Date received</label>
          <input id="pay-date" type="date" className={`${field} mt-1.5`} value={paidOn} max={todayIso()} onChange={(e) => setPaidOn(e.target.value)} />
        </div>
        <div>
          <span className={label}>Paid by</span>
          <div className="mt-1.5">
            <Segmented<PaymentMethod> label="How it was paid" value={method} onChange={setMethod}
              options={[{ value: 'CHECK', label: 'Check' }, { value: 'ZELLE', label: 'Zelle' }, { value: 'CASH', label: 'Cash' }]} />
          </div>
        </div>
        <div className="sm:col-span-2 lg:col-span-1">
          <label className={label} htmlFor="pay-reference">
            {method === 'CHECK' ? 'Check number' : method === 'ZELLE' ? 'Zelle name or note' : 'Reference'} <span className="font-normal text-gray-400">(optional)</span>
          </label>
          <input id="pay-reference" className={`${field} mt-1.5`} value={reference} maxLength={100} onChange={(e) => setReference(e.target.value)} />
        </div>
      </div>

      <div className="overflow-hidden rounded-xl border border-gray-200">
        {targets.map((t, i) => (
          <div key={t.key} className={`flex flex-wrap items-center justify-between gap-3 px-4 py-3 ${i > 0 ? 'border-t border-gray-100' : ''}`}>
            <div className="min-w-0">
              <label htmlFor={`pay-${t.key}`} className="block text-sm font-medium text-gray-900">{t.label}</label>
              <div className="text-xs tabular-nums text-gray-500">
                {t.balance > 0 ? <>Balance {money(t.balance)}</> : t.balance < 0 ? <>Credit {money(-t.balance)}</> : 'Nothing due'}
              </div>
            </div>
            <div className="flex items-center gap-2">
              {t.balance > 0 && (
                <button type="button" className={btn.quiet} onClick={() => setAmounts({ ...amounts, [t.key]: String(t.balance) })}>Full balance</button>
              )}
              <div className="relative w-36">
                <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-gray-400">$</span>
                <input id={`pay-${t.key}`} className={`${field} pl-7 text-right font-semibold tabular-nums`} inputMode="decimal" placeholder="0"
                  value={amounts[t.key] ?? ''} onChange={(e) => setAmounts({ ...amounts, [t.key]: clean(e.target.value) })} />
              </div>
            </div>
          </div>
        ))}
      </div>

      <div>
        <label className={label} htmlFor="pay-note">Note <span className="font-normal text-gray-400">(optional)</span></label>
        <input id="pay-note" className={`${field} mt-1.5`} value={note} maxLength={500} onChange={(e) => setNote(e.target.value)} />
      </div>

      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="text-sm text-gray-600">
          Total received <span className="ml-1 text-lg font-semibold tabular-nums text-gray-900">{money(total)}</span>
        </div>
        <div className="flex gap-2">
          {onCancel && <button type="button" className={btn.secondary} onClick={onCancel}>Cancel</button>}
          <button type="submit" className={btn.primary} disabled={lines.length === 0 || !paidOn || save.isPending}>
            {save.isPending ? 'Saving…' : 'Record payment'}
          </button>
        </div>
      </div>
    </form>
  );
}

/**
 * Payments received, newest first. A voided payment stays in the list, struck through, with the
 * reason. Voiding asks for a reason first.
 */
export function PaymentHistory({ payments, canVoid, showFor = true, onChanged }: {
  payments: Payment[]; canVoid: boolean; showFor?: boolean; onChanged: () => void;
}) {
  const [voiding, setVoiding] = useState<number | null>(null);
  const [reason, setReason] = useState('');
  const [error, setError] = useState<string | null>(null);

  const doVoid = useMutation({
    mutationFn: async (id: number) => api.post(`/finance/FMB/payments/${id}/void`, { reason: reason.trim() }),
    onSuccess: () => { setVoiding(null); setReason(''); setError(null); onChanged(); },
    onError: (e) => setError(errMsg(e)),
  });

  if (payments.length === 0) return <p className="px-5 py-8 text-center text-sm text-gray-500">No payments recorded yet.</p>;
  const columns = (showFor ? 6 : 5) + (canVoid ? 1 : 0);

  return (
    <div className="relative overflow-x-auto">
      <table className="min-w-full text-sm">
        <thead className={table.head}>
          <tr>
            <th className={table.th}>Date</th>
            {showFor && <th className={table.th}>For</th>}
            <th className={table.th}>Paid by</th>
            <th className={`${table.th} text-right`}>Amount</th>
            <th className={table.th}>Note</th>
            <th className={table.th}>Recorded by</th>
            {canVoid && <th className={`${table.th} text-right`}><span className="sr-only">Actions</span></th>}
          </tr>
        </thead>
        <tbody className={table.body}>
          {payments.map((p) => (
            <Fragment key={p.id}>
              <tr className={p.voided ? 'bg-gray-50/60 text-gray-400' : table.row}>
                <td className={`${table.td} whitespace-nowrap tabular-nums`}>{dateText(p.paidOn)}</td>
                {showFor && <td className={table.td}>{paymentFor(p)}</td>}
                <td className={`${table.td} whitespace-nowrap`}>
                  {p.method ? METHOD_TEXT[p.method] : <span className="text-gray-400">Not recorded</span>}
                  {p.reference && <span className="ml-1.5 tabular-nums text-gray-500">#{p.reference}</span>}
                </td>
                <td className={`${table.td} text-right tabular-nums ${p.voided ? 'line-through' : 'font-semibold text-gray-900'}`}>{money(p.amount)}</td>
                <td className={`${table.td} min-w-[12rem] max-w-[18rem]`}>
                  {p.voided
                    ? <span className="inline-flex flex-wrap items-center gap-2"><StatusPill tone="gray">Voided</StatusPill><span>{p.voidReason}</span></span>
                    : <span className="text-gray-600">{p.note ?? ''}</span>}
                </td>
                <td className={`${table.td} whitespace-nowrap text-gray-500`}>{p.voided ? p.voidedBy ?? '' : p.imported ? 'Import' : p.recordedBy ?? ''}</td>
                {canVoid && (
                  <td className="px-4 py-2 text-right">
                    {!p.voided && p.fromCheck && (
                      <span className="whitespace-nowrap text-xs text-gray-400" title="To undo this, use the check under Post-dated checks">From a held check</span>
                    )}
                    {!p.voided && !p.fromCheck && (
                      <button type="button" className={iconAction('red')} title="Void this payment" aria-label={`Void the payment of ${money(p.amount)} on ${dateText(p.paidOn)}`}
                        onClick={() => { setVoiding(voiding === p.id ? null : p.id); setReason(''); setError(null); }}>
                        <BanIcon />
                      </button>
                    )}
                  </td>
                )}
              </tr>
              {voiding === p.id && (
                <tr className="bg-red-50/50">
                  <td colSpan={columns} className="px-4 py-3">
                    <form className="flex flex-wrap items-end gap-3" onSubmit={(e) => { e.preventDefault(); if (reason.trim()) doVoid.mutate(p.id); }}>
                      <div className="min-w-[14rem] flex-1">
                        <label className={label} htmlFor={`void-${p.id}`}>Why is this payment being voided?</label>
                        <input id={`void-${p.id}`} className={`${field} mt-1.5`} value={reason} maxLength={255} autoFocus
                          onChange={(e) => setReason(e.target.value)} placeholder="e.g. Entered for the wrong family" />
                      </div>
                      <button type="button" className={btn.secondary} onClick={() => setVoiding(null)}>Keep payment</button>
                      <button type="submit" className={btn.danger} disabled={!reason.trim() || doVoid.isPending}>Void payment</button>
                    </form>
                    {error && <p className="mt-2 text-sm text-red-700" role="alert">{error}</p>}
                    <p className="mt-2 text-xs text-gray-500">A voided payment stays in the history but no longer counts. To correct an amount, void it and record it again.</p>
                  </td>
                </tr>
              )}
            </Fragment>
          ))}
        </tbody>
      </table>
    </div>
  );
}
