import { Fragment, useEffect, useRef, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '../../../../api/client';
import { FundCode, METHOD_TEXT, PaymentMethod, todayIso, useFund } from '../../../../lib/finance';
import { Payee, Payout, dollars, recordUrl } from '../../../../lib/expenses';
import { errMsg } from '../../../../lib/webinars';
import { Avatar, CheckIcon, ConfirmDialog, DownloadIcon, Notice, PlusIcon, StatusPill, btn, card, dateText, field, label, table } from '../ui';
import ExpenseShell, { FinanceLocked, fundShortName, useRouteFund } from './ExpenseShell';
import FundPaidForm from './FundPaidForm';

type Fund = ReturnType<typeof useFund>;

const METHODS: PaymentMethod[] = ['ZELLE', 'CHECK', 'CASH'];
const cents = (n: number) => Math.round(n * 100);
const firstName = (name: string) => name.split(' ')[0] || name;

/** The queries an approval, a payment, a void or a fund-paid expense changes, for this fund. */
export function invalidateExpenses(qc: ReturnType<typeof useQueryClient>, code: FundCode) {
  qc.invalidateQueries({ queryKey: ['finance-expense-to-pay', code] });
  qc.invalidateQueries({ queryKey: ['finance-expense-payouts', code] });
  qc.invalidateQueries({ queryKey: ['finance-expenses', code] });
  qc.invalidateQueries({ queryKey: ['finance-expense-counts', code] });
  qc.invalidateQueries({ queryKey: ['finance-expense-review', code] });
  qc.invalidateQueries({ queryKey: ['expenses-mine'] });
  qc.invalidateQueries({ queryKey: ['expenses-team'] });
}

/** Everyone the fund owes, one person's approved lines to pay, and the payments already made. */
export default function ExpensePay() {
  const code = useRouteFund();
  const fund = useFund(code ?? 'FMB');
  if (!code) return <FinanceLocked title="Finance" message="Page not found." />;
  return (
    <ExpenseShell fund={fund} title="To pay"
      subtitle="Everything approved and not yet paid, grouped by person. One payment can cover many receipts.">
      <PayBody fund={fund} />
    </ExpenseShell>
  );
}

function PayBody({ fund }: { fund: Fund }) {
  const code = fund.code;
  const d = fund.department;
  const canReview = !!d?.canReviewExpenses;
  const qc = useQueryClient();
  const payees = useQuery<Payee[]>({
    queryKey: ['finance-expense-to-pay', code],
    queryFn: async () => (await api.get(`/finance/${code}/expenses/to-pay`)).data,
    enabled: !!d,
    retry: false,
  });
  const yearId = fund.year?.id ?? null;
  const payouts = useQuery<Payout[]>({
    queryKey: ['finance-expense-payouts', code, yearId],
    queryFn: async () => (await api.get(`/finance/${code}/expenses/payouts${yearId ? `?yearId=${yearId}` : ''}`)).data,
    enabled: !!d,
    retry: false,
  });

  const list = payees.data ?? [];
  const [selectedId, setSelectedId] = useState<number | null>(null);
  const [done, setDone] = useState<string | null>(null);
  // The payment just recorded, so its record can be downloaded from the notice.
  const [recorded, setRecorded] = useState<Payout | null>(null);
  // A payment the server refused. Kept here, not in the person's card, so it stays on screen
  // after the refetch even when that person is no longer owed anything; cleared on the next action.
  const [refused, setRefused] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);
  const detailRef = useRef<HTMLDivElement>(null);
  const selected = list.find((p) => p.personId === selectedId) ?? list[0] ?? null;
  const totalCents = list.reduce((s, p) => s + cents(p.total), 0);

  const pick = (id: number) => {
    setSelectedId(id);
    setDone(null);
    setRefused(null);
    if (window.matchMedia('(max-width: 1023px)').matches) {
      requestAnimationFrame(() => detailRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' }));
    }
  };

  const changed = (message: string, payout: Payout | null = null) => {
    setDone(message);
    setRecorded(payout);
    setRefused(null);
    invalidateExpenses(qc, code);
  };

  if (payees.isLoading) return <div className="h-64 animate-pulse rounded-2xl bg-gray-200" aria-busy="true" aria-label="Loading" />;
  if (payees.error) return <Notice tone="error">{errMsg(payees.error)}</Notice>;

  return (
    <div className="space-y-6">
      {done && (
        <Notice tone="success">
          <p>{done}</p>
          {recorded && (
            <p className="mt-1">
              {recorded.recordEmailedAt
                ? 'The payment record was emailed. '
                : d?.emailOn ? 'The payment record could not be emailed. ' : 'Email is off, so nothing was sent. '}
              <a href={recordUrl(code, recorded.id)} className="font-semibold underline">Download the payment record</a>
              {!recorded.recordEmailedAt && ' and keep it with your files.'}
            </p>
          )}
        </Notice>
      )}
      {refused && <Notice tone="error">{refused}</Notice>}

      {list.length === 0 ? (
        <div className={`${card} px-6 py-14 text-center`}>
          <span className="mx-auto flex h-12 w-12 items-center justify-center rounded-full bg-emerald-50 text-emerald-700 ring-1 ring-inset ring-emerald-100">
            <CheckIcon className="h-6 w-6" />
          </span>
          <p className="mt-4 font-semibold text-gray-900">Nobody is waiting to be paid.</p>
          <p className="mt-1 text-sm text-gray-500">Approved receipts show here until the person is paid back.</p>
        </div>
      ) : (
        <div className="grid grid-cols-1 gap-5 lg:grid-cols-[minmax(0,17rem)_minmax(0,1fr)]">
          <section aria-labelledby="owed-title" className="space-y-3">
            <div className={`${card} px-4 py-4`}>
              <h2 id="owed-title" className="text-[11px] font-semibold uppercase tracking-wider text-gray-500">To pay in all</h2>
              <div className="mt-1 text-2xl font-bold tabular-nums text-gray-900">{dollars(totalCents / 100)}</div>
              <div className="text-sm text-gray-500">to {list.length} {list.length === 1 ? 'person' : 'people'}</div>
            </div>
            <ul className="space-y-2">
              {list.map((p) => {
                const on = selected?.personId === p.personId;
                const name = p.name ?? 'Unknown person';
                return (
                  <li key={p.personId}>
                    <button type="button" onClick={() => pick(p.personId)} aria-current={on ? 'true' : undefined}
                      className={`flex min-h-[44px] w-full items-center gap-3 rounded-xl border p-3 text-left transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-purple-600 ${
                        on ? 'border-purple-300 bg-purple-50 ring-1 ring-inset ring-purple-200' : 'border-gray-200 bg-white hover:bg-gray-50'}`}>
                      <Avatar name={name} />
                      <span className="min-w-0 flex-1">
                        <span className="block truncate text-sm font-semibold text-gray-900">{name}</span>
                        <span className="block text-xs text-gray-500">
                          {p.receiptCount} {p.receiptCount === 1 ? 'receipt' : 'receipts'}{p.oldest ? ` · oldest ${dateText(p.oldest)}` : ''}
                        </span>
                      </span>
                      <span className="flex-shrink-0 text-sm font-semibold tabular-nums text-gray-900">{dollars(p.total)}</span>
                    </button>
                  </li>
                );
              })}
            </ul>
          </section>

          <div ref={detailRef} className="min-w-0 scroll-mt-28">
            {selected && (
              <PayCard key={selected.personId} payee={selected} code={code} canReview={canReview}
                emailOn={!!d?.emailOn} recordsEmail={d?.recordsEmail ?? null}
                onPaid={(message, payout) => changed(message, payout ?? null)}
                onRefused={(message) => { setDone(null); setRefused(message); invalidateExpenses(qc, code); }}
                onAct={() => setRefused(null)} />
            )}
          </div>
        </div>
      )}

      <section aria-labelledby="payouts-title" className="space-y-3">
        <div className="flex flex-wrap items-end justify-between gap-3">
          <div>
            <h2 id="payouts-title" className="text-base font-semibold text-gray-900">Recent payments</h2>
            {fund.year && <p className="text-sm text-gray-500">Paid within {fund.year.label}.</p>}
          </div>
          {canReview && !adding && (
            <button type="button" className={`${btn.secondary} min-h-[44px]`} onClick={() => { setAdding(true); setDone(null); setRefused(null); }}>
              <PlusIcon /> Add an expense paid from the fund
            </button>
          )}
        </div>

        {adding && (
          <FundPaidForm code={code} onCancel={() => setAdding(false)}
            onSaved={(message) => { setAdding(false); changed(message); }} />
        )}

        <div className={table.wrap}>
          {payouts.isLoading
            ? <div className="h-24 animate-pulse bg-gray-100" aria-busy="true" aria-label="Loading" />
            : payouts.error
              ? <div className="p-4"><Notice tone="error">{errMsg(payouts.error)}</Notice></div>
              : <PayoutTable payouts={payouts.data ?? []} code={code} canVoid={canReview} emailOn={!!d?.emailOn}
                  onVoided={changed} onEmailed={(message) => changed(message)}
                  onRefused={() => invalidateExpenses(qc, code)} />}
        </div>
      </section>
    </div>
  );
}

/** One person's approved lines, each with a tick box, and the form that records the payment. */
function PayCard({ payee, code, canReview, emailOn, recordsEmail, onPaid, onRefused, onAct }: {
  payee: Payee; code: FundCode; canReview: boolean; emailOn: boolean; recordsEmail: string | null;
  onPaid: (message: string, payout?: Payout) => void;
  /** The server said no: show its words outside the dialog and refetch, so the lines on screen are current. */
  onRefused: (message: string) => void;
  /** The treasurer is trying again: the last refusal can go. */
  onAct: () => void;
}) {
  const name = payee.name ?? 'Unknown person';
  const [ticked, setTicked] = useState<Set<number>>(() => new Set(payee.lines.map((l) => l.lineId)));
  const [paidOn, setPaidOn] = useState(todayIso());
  const [method, setMethod] = useState<PaymentMethod>('ZELLE');
  const [reference, setReference] = useState('');
  const [confirming, setConfirming] = useState(false);
  const [busy, setBusy] = useState(false);
  // The line whose receipt's approval is about to be undone.
  const [undoing, setUndoing] = useState<Payee['lines'][number] | null>(null);

  // A refresh may drop lines (paid elsewhere): only lines still listed count.
  useEffect(() => {
    setTicked((t) => new Set([...t].filter((id) => payee.lines.some((l) => l.lineId === id))));
  }, [payee]);

  const chosen = payee.lines.filter((l) => ticked.has(l.lineId));
  const payCents = chosen.reduce((s, l) => s + cents(l.amount), 0);
  const allTicked = chosen.length === payee.lines.length;
  const short = fundShortName(code);
  const toggle = (id: number) => setTicked((t) => {
    const n = new Set(t);
    if (n.has(id)) n.delete(id); else n.add(id);
    return n;
  });
  const ready = chosen.length > 0 && paidOn !== '' && paidOn <= todayIso();

  const record = async () => {
    setBusy(true);
    try {
      const payout: Payout = (await api.post(`/finance/${code}/expenses/payouts`, {
        payeePersonId: payee.personId, lineIds: chosen.map((l) => l.lineId), paidOn, method,
        reference: reference.trim() || null,
      })).data;
      setConfirming(false);
      onPaid(`Recorded a payment of ${dollars(payCents / 100)} to ${name}.`, payout);
    } catch (e) {
      setConfirming(false);
      onRefused(errMsg(e));
    } finally {
      setBusy(false);
    }
  };

  /** Sends the receipt back to "To review", so it can be corrected, sent back to the shopper or withdrawn. */
  const undo = async () => {
    if (!undoing) return;
    setBusy(true);
    try {
      await api.post(`/finance/${code}/expenses/receipts/${undoing.receiptId}/reopen`, {});
      setUndoing(null);
      onPaid(`The ${undoing.storeName ?? 'receipt'} of ${dateText(undoing.expenseDate)} is back under To review.`);
    } catch (e) {
      setUndoing(null);
      onRefused(errMsg(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <article className={`${card} overflow-hidden`} aria-labelledby="pay-title">
      <header className="flex flex-wrap items-start justify-between gap-4 border-b border-gray-100 px-5 py-4 sm:px-6">
        <div className="min-w-0">
          <h2 id="pay-title" className="text-lg font-semibold text-gray-900">Pay {name}</h2>
          <p className="text-sm text-gray-500">
            {payee.receiptCount} approved {payee.receiptCount === 1 ? 'receipt' : 'receipts'}.{canReview ? ' Untick any you are not paying today.' : ''}
          </p>
        </div>
        <div className="text-right">
          <div className="text-[11px] font-semibold uppercase tracking-wider text-gray-500">{canReview ? 'This payment' : 'Owed'}</div>
          <div className="text-2xl font-bold tabular-nums text-gray-900">{dollars((canReview ? payCents : cents(payee.total)) / 100)}</div>
        </div>
      </header>

      <div className="relative overflow-x-auto">
        <table className="min-w-full text-sm">
          <thead className={table.head}>
            <tr>
              {canReview && (
                <th className="w-12 px-4 py-3">
                  <label className="flex h-11 w-11 -m-3 items-center justify-center">
                    <input type="checkbox" className="h-5 w-5 rounded border-gray-300 text-purple-700" checked={allTicked}
                      onChange={() => setTicked(allTicked ? new Set() : new Set(payee.lines.map((l) => l.lineId)))} />
                    <span className="sr-only">Tick every line</span>
                  </label>
                </th>
              )}
              <th className={table.th}>Receipt</th>
              <th className={table.th}>For</th>
              <th className={table.th}>Category</th>
              <th className={`${table.th} text-right`}>Amount</th>
              {canReview && <th className={`${table.th} text-right`}><span className="sr-only">Actions</span></th>}
            </tr>
          </thead>
          <tbody className={table.body}>
            {payee.lines.map((l) => (
              <tr key={l.lineId} className={canReview && !ticked.has(l.lineId) ? 'text-gray-400' : table.row}>
                {canReview && (
                  <td className="px-4 py-1">
                    <label className="flex h-11 w-11 -mx-3 items-center justify-center">
                      <input type="checkbox" className="h-5 w-5 rounded border-gray-300 text-purple-700"
                        checked={ticked.has(l.lineId)} onChange={() => toggle(l.lineId)} />
                      <span className="sr-only">Pay {l.storeName ?? 'receipt'} of {dateText(l.expenseDate)}, {dollars(l.amount)}</span>
                    </label>
                  </td>
                )}
                <td className={table.td}>
                  <div className="font-medium">{l.storeName ?? 'Receipt'}</div>
                  <div className="whitespace-nowrap text-xs text-gray-500">{dateText(l.expenseDate)}</div>
                </td>
                <td className={table.td}>{l.eventLabel ?? `${short}, general`}</td>
                <td className={table.td}>
                  {l.categoryName ?? 'Category'}
                  {l.description && <div className="text-xs text-gray-500">{l.description}</div>}
                </td>
                <td className={`${table.td} text-right font-medium tabular-nums`}>{dollars(l.amount)}</td>
                {canReview && (
                  <td className={`${table.td} whitespace-nowrap text-right`}>
                    <button type="button" className={`${btn.quiet} min-h-[44px]`}
                      aria-label={`Undo the approval of ${l.storeName ?? 'the receipt'} of ${dateText(l.expenseDate)}`}
                      onClick={() => { onAct(); setUndoing(l); }}>
                      Undo approval
                    </button>
                  </td>
                )}
              </tr>
            ))}
          </tbody>
        </table>
      </div>

      {canReview ? (
        <>
          <div className="grid grid-cols-1 gap-4 border-t border-gray-100 px-5 py-4 sm:grid-cols-2 sm:px-6">
            <div className="min-w-0">
              <label className={label} htmlFor="pay-on">Paid on</label>
              <input id="pay-on" type="date" className={`${field} mt-1`} value={paidOn} max={todayIso()}
                onChange={(e) => setPaidOn(e.target.value)} />
            </div>
            <div className="min-w-0">
              <span className={label} id="pay-by">Paid by</span>
              <div className="mt-1 flex rounded-xl bg-gray-100 p-1" role="group" aria-labelledby="pay-by">
                {METHODS.map((m) => (
                  <button key={m} type="button" aria-pressed={method === m} onClick={() => setMethod(m)}
                    className={`min-h-[44px] flex-1 rounded-lg px-3 text-sm font-medium transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-purple-600 ${
                      method === m ? 'bg-white text-gray-900 shadow-sm' : 'text-gray-600 hover:text-gray-900'}`}>
                    {METHOD_TEXT[m]}
                  </button>
                ))}
              </div>
            </div>
            <div className="min-w-0 sm:col-span-2">
              <label className={label} htmlFor="pay-ref">Zelle note or check number <span className="font-normal text-gray-500">(optional)</span></label>
              <input id="pay-ref" className={`${field} mt-1`} maxLength={100} value={reference} onChange={(e) => setReference(e.target.value)} />
            </div>
          </div>
          <footer className="flex flex-wrap items-center justify-between gap-3 border-t border-gray-100 bg-gray-50/70 px-5 py-4 sm:px-6">
            <span className="text-sm text-gray-500">{firstName(name)} will see these as paid, with the date.</span>
            <button type="button" className={`${btn.primary} min-h-[44px]`} disabled={!ready || busy}
              onClick={() => { onAct(); setConfirming(true); }}>
              Record payment of {dollars(payCents / 100)}
            </button>
          </footer>
        </>
      ) : (
        <footer className="border-t border-gray-100 bg-gray-50/70 px-5 py-4 text-sm text-gray-500 sm:px-6">
          Only the {short} treasurer records payments.
        </footer>
      )}

      {confirming && (
        <ConfirmDialog title={`Record a payment of ${dollars(payCents / 100)}?`} confirmText="Record payment"
          busy={busy} onConfirm={record} onCancel={() => setConfirming(false)}>
          {name}, by {METHOD_TEXT[method]} on {dateText(paidOn)}{reference.trim() ? ` (${reference.trim()})` : ''}, for{' '}
          {chosen.length} {chosen.length === 1 ? 'line' : 'lines'}. They will see these as paid.
          <span className="mt-2 block">
            {emailOn
              ? `The payment record, with the receipts, is emailed to ${firstName(name)}${recordsEmail ? ` and to ${recordsEmail}` : ''}.`
              : 'Email is off, so no payment record is emailed. You can download it afterwards.'}
          </span>
        </ConfirmDialog>
      )}
      {undoing && (
        <ConfirmDialog title="Undo this approval?" confirmText="Undo approval"
          busy={busy} onConfirm={undo} onCancel={() => setUndoing(null)}>
          The {undoing.storeName ?? 'receipt'} of {dateText(undoing.expenseDate)} goes back under To review, with every {short} part
          of it that is approved and not paid. From there you can correct it or send it back to {firstName(name)}.
        </ConfirmDialog>
      )}
    </article>
  );
}

/** Payments made, newest first. A voided one stays, struck through, with its reason. */
function PayoutTable({ payouts, code, canVoid, emailOn, onVoided, onEmailed, onRefused }: {
  payouts: Payout[]; code: FundCode; canVoid: boolean; emailOn: boolean; onVoided: (message: string) => void;
  onEmailed: (message: string) => void;
  /** A void was refused: refetch, so the list shows whether it was voided or changed meanwhile. */
  onRefused: () => void;
}) {
  const [voiding, setVoiding] = useState<number | null>(null);
  const [emailError, setEmailError] = useState<{ id: number; message: string } | null>(null);
  const [sending, setSending] = useState<number | null>(null);
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (payouts.length === 0) return <p className={table.empty}>No payments recorded yet.</p>;
  const columns = 6 + (canVoid ? 1 : 0);

  const send = async (p: Payout) => {
    setSending(p.id);
    setError(null);
    try {
      await api.post(`/finance/${code}/expenses/payouts/${p.id}/email`, {});
      onEmailed(`Emailed the payment record to ${p.payeeName ?? 'the person paid'}.`);
    } catch (e) {
      setVoiding(null);
      setEmailError({ id: p.id, message: errMsg(e) });
    } finally {
      setSending(null);
    }
  };

  const doVoid = async (p: Payout) => {
    setBusy(true);
    setError(null);
    try {
      await api.post(`/finance/${code}/expenses/payouts/${p.id}/void`, { reason: reason.trim() });
      setVoiding(null);
      setReason('');
      onVoided(`Voided the payment of ${dollars(p.amount)} to ${p.payeeName ?? 'this person'}. Its expenses are owed again.`);
    } catch (e) {
      // The message stays beside the form until the treasurer acts again; the refetch keeps the form open.
      setError(errMsg(e));
      onRefused();
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="relative overflow-x-auto">
      <table className="min-w-full text-sm">
        <thead className={table.head}>
          <tr>
            <th className={table.th}>Date</th>
            <th className={table.th}>Person</th>
            <th className={table.th}>Method</th>
            <th className={table.th}>Reference</th>
            <th className={`${table.th} text-right`}>Amount</th>
            <th className={table.th}>Payment record</th>
            {canVoid && <th className={`${table.th} text-right`}><span className="sr-only">Actions</span></th>}
          </tr>
        </thead>
        <tbody className={table.body}>
          {payouts.map((p) => (
            <Fragment key={p.id}>
              <tr className={p.voided ? 'bg-gray-50/60 text-gray-400' : table.row}>
                <td className={`${table.td} whitespace-nowrap tabular-nums`}>{dateText(p.paidOn)}</td>
                <td className={`${table.td} ${p.voided ? 'line-through' : 'font-medium text-gray-900'}`}>{p.payeeName ?? 'Unknown person'}</td>
                <td className={`${table.td} whitespace-nowrap`}>{METHOD_TEXT[p.method] ?? p.method}</td>
                <td className={`${table.td} max-w-[14rem] break-words`}>
                  {p.voided
                    ? <span className="inline-flex flex-wrap items-center gap-2"><StatusPill tone="gray">Voided</StatusPill><span>{p.voidReason}</span></span>
                    : <span className="text-gray-600">{p.reference ?? ''}</span>}
                </td>
                <td className={`${table.td} text-right tabular-nums ${p.voided ? 'line-through' : 'font-semibold text-gray-900'}`}>{dollars(p.amount)}</td>
                <td className={`${table.td} whitespace-nowrap`}>
                  {!p.voided && (
                    <>
                      <a href={recordUrl(code, p.id)} className="inline-flex items-center gap-1 font-medium text-purple-700 hover:text-purple-900 hover:underline"
                        aria-label={`Download the record of the payment to ${p.payeeName ?? 'this person'} on ${dateText(p.paidOn)}`}>
                        <DownloadIcon className="h-4 w-4" /> Download
                      </a>
                      <div className="mt-0.5 text-xs text-gray-500">
                        {p.recordEmailedAt ? `Emailed ${dateText(p.recordEmailedAt.slice(0, 10))}` : emailOn ? 'Not emailed' : 'Email is off'}
                        {canVoid && emailOn && (
                          <button type="button" className={`${btn.quiet} ml-2 text-xs`} disabled={sending === p.id} onClick={() => send(p)}>
                            {sending === p.id ? 'Sending…' : p.recordEmailedAt ? 'Send again' : 'Send'}
                          </button>
                        )}
                      </div>
                      {emailError?.id === p.id && <div className="mt-0.5 max-w-[16rem] whitespace-normal text-xs text-red-700" role="alert">{emailError.message}</div>}
                    </>
                  )}
                </td>
                {canVoid && (
                  <td className="px-4 py-1 text-right">
                    {!p.voided && (
                      <button type="button" className={`${btn.quiet} min-h-[44px] px-2 text-red-700 hover:text-red-800`}
                        aria-label={`Void the payment of ${dollars(p.amount)} to ${p.payeeName ?? 'this person'} on ${dateText(p.paidOn)}`}
                        onClick={() => { setVoiding(voiding === p.id ? null : p.id); setReason(''); setError(null); }}>
                        Void
                      </button>
                    )}
                  </td>
                )}
              </tr>
              {voiding === p.id && (
                <tr className="bg-red-50/50">
                  <td colSpan={columns} className="px-4 py-3">
                    <form className="flex flex-wrap items-end gap-3" onSubmit={(e) => { e.preventDefault(); if (reason.trim() && !busy) doVoid(p); }}>
                      <div className="min-w-[12rem] flex-1">
                        <label className={label} htmlFor={`void-${p.id}`}>Why is this payment being voided?</label>
                        <input id={`void-${p.id}`} className={`${field} mt-1.5`} value={reason} maxLength={300} autoFocus
                          onChange={(e) => setReason(e.target.value)} placeholder="e.g. Paid to the wrong person" />
                      </div>
                      <button type="button" className={`${btn.secondary} min-h-[44px]`} onClick={() => setVoiding(null)}>Keep payment</button>
                      <button type="submit" className={`${btn.danger} min-h-[44px]`} disabled={!reason.trim() || busy}>Void payment</button>
                    </form>
                    {error && <p className="mt-2 text-sm text-red-700" role="alert">{error}</p>}
                    <p className="mt-2 text-xs text-gray-500">A voided payment stays in the list. Its expenses go back to To pay.</p>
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
