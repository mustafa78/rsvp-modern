import { useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '../../../api/client';
import { money, useFmb } from '../../../lib/finance';
import { errMsg } from '../../../lib/webinars';
import FinanceShell from './FinanceShell';
import { Avatar, Notice, btn, card, field, label, table } from './ui';

type Row = { personId: number; itsNumber: string; name: string; email: string | null; due: number; checksHeld: number; lastRemindedAt: string | null; timesReminded: number };
type Preview = { emailReady: boolean; howToPay: string | null; families: Row[] };
type Result = { sent: number; failed: string[]; skipped: number };

/** A family reminded within this many days starts unticked, so nobody is reminded twice by accident. */
const RECENT_DAYS = 7;

const daysSince = (iso: string) => Math.floor((Date.now() - new Date(iso).getTime()) / 86_400_000);
const whenText = (iso: string) => {
  const days = daysSince(iso);
  if (days <= 0) return 'today';
  if (days === 1) return 'yesterday';
  return new Date(iso).toLocaleDateString('en-US', { month: 'short', day: 'numeric' });
};

/** The treasurer picks who gets a balance-due email and sends them. Nothing is sent on a schedule. */
export default function FmbReminders() {
  const fmb = useFmb();
  const qc = useQueryClient();
  const yearId = fmb.year?.id;
  const [picked, setPicked] = useState<Set<number>>(new Set());
  const [howToPay, setHowToPay] = useState('');
  const [confirming, setConfirming] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<Result | null>(null);

  const canCollect = !!fmb.department?.canCollect;
  const { data, isLoading, error: loadError } = useQuery<Preview>({
    queryKey: ['finance-reminders', yearId],
    queryFn: async () => (await api.get(`/finance/FMB/years/${yearId}/reminders/preview`)).data,
    enabled: !!yearId && canCollect,
  });

  const canReceive = (r: Row) => !!r.email;
  const recent = (r: Row) => r.lastRemindedAt !== null && daysSince(r.lastRemindedAt) < RECENT_DAYS;

  // Start with everyone ticked except families reminded in the last few days.
  useEffect(() => {
    if (!data) return;
    setPicked(new Set(data.families.filter((r) => canReceive(r) && !recent(r)).map((r) => r.personId)));
    setHowToPay((current) => current || data.howToPay || '');
    // Only when the list itself changes.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [data]);

  const rows = data?.families ?? [];
  const selectable = rows.filter(canReceive);
  const chosen = useMemo(() => rows.filter((r) => picked.has(r.personId)), [rows, picked]);
  const chosenTotal = chosen.reduce((sum, r) => sum + r.due, 0);
  const allPicked = selectable.length > 0 && selectable.every((r) => picked.has(r.personId));
  const open = fmb.year?.status === 'OPEN';
  const ready = !!data?.emailReady && open;

  const toggle = (id: number) => {
    const next = new Set(picked);
    if (next.has(id)) next.delete(id); else next.add(id);
    setPicked(next);
    setConfirming(false);
  };

  const send = useMutation({
    mutationFn: async () =>
      (await api.post(`/finance/FMB/years/${yearId}/reminders/send`, { personIds: chosen.map((r) => r.personId), howToPay })).data as Result,
    onSuccess: (r) => { setResult(r); setError(null); setConfirming(false); qc.invalidateQueries({ queryKey: ['finance-reminders', yearId] }); },
    onError: (e) => { setError(errMsg(e)); setResult(null); setConfirming(false); },
  });

  return (
    <FinanceShell fmb={fmb} title="Reminders" subtitle="Email families their balance due. You choose who receives one; nothing is sent automatically.">
      {!canCollect ? (
        <Notice>Only the FMB treasurer can send reminders.</Notice>
      ) : (
        <div className="space-y-5">
          {loadError && <Notice tone="error">{errMsg(loadError)}</Notice>}
          {error && <Notice tone="error">{error}</Notice>}
          {data && !data.emailReady && (
            <Notice tone="warn" title="Email is not set up on this site">
              Reminders cannot be sent from here. You can still see who has a balance due.
            </Notice>
          )}
          {fmb.year && !open && <Notice tone="warn">This year is not open, so reminders cannot be sent.</Notice>}
          {result && (
            <Notice tone={result.failed.length > 0 ? 'warn' : 'success'}
              title={`${result.sent} ${result.sent === 1 ? 'reminder' : 'reminders'} sent`}>
              {result.skipped > 0 && `${result.skipped} left out because nothing is due any more. `}
              {result.failed.length > 0 && `Could not be sent to: ${result.failed.join('; ')}. Check the email address on the Users page.`}
            </Notice>
          )}

          <section className={`${card} grid grid-cols-1 gap-6 p-5 sm:p-6 lg:grid-cols-2`}>
            <div>
              <label className={label} htmlFor="how-to-pay">How to pay</label>
              <textarea id="how-to-pay" rows={4} maxLength={1000} value={howToPay} onChange={(e) => setHowToPay(e.target.value)}
                className={`${field} mt-1.5 h-auto py-2.5`} placeholder="e.g. Zelle to …, or a check payable to … handed to the treasurer." />
              <p className="mt-1.5 text-xs text-gray-500">Shown in every reminder and remembered for next time.</p>
            </div>
            <div>
              <h2 className="text-sm font-medium text-gray-700">What each email says</h2>
              <ul className="mt-1.5 list-disc space-y-1 pl-5 text-sm text-gray-600">
                <li>The family's own takhmeen and Zabihat, what has been paid, and the balance.</li>
                <li>Any Fateha thaali or hoob of theirs that is still unpaid.</li>
                <li>How to pay, and to speak to the treasurer if a figure looks wrong.</li>
              </ul>
              <p className="mt-2 text-xs text-gray-500">The subject line carries no amount. It goes to the head of family's email address only.</p>
            </div>
          </section>

          <div className={table.wrap}>
            <div className="flex flex-wrap items-center justify-between gap-3 border-b border-gray-100 px-5 py-4">
              <div>
                <div className="font-semibold text-gray-900">
                  <span className="tabular-nums">{chosen.length}</span> of <span className="tabular-nums">{rows.length}</span> families chosen
                  <span className="mx-1.5 text-gray-300" aria-hidden="true">·</span>
                  <span className="tabular-nums">{money(chosenTotal)}</span> due
                </div>
                <div className="mt-0.5 text-sm text-gray-500">Families reminded in the last {RECENT_DAYS} days start unticked.</div>
              </div>
              {confirming ? (
                <div className="flex flex-wrap items-center gap-2">
                  <span className="text-sm text-gray-700">Send {chosen.length} {chosen.length === 1 ? 'email' : 'emails'} now?</span>
                  <button type="button" className={btn.secondary} onClick={() => setConfirming(false)}>Cancel</button>
                  <button type="button" className={btn.primary} onClick={() => send.mutate()} disabled={send.isPending}>
                    {send.isPending ? 'Sending…' : 'Yes, send'}
                  </button>
                </div>
              ) : (
                <button type="button" className={btn.primary} disabled={!ready || chosen.length === 0} onClick={() => { setConfirming(true); setResult(null); }}>
                  Send {chosen.length} {chosen.length === 1 ? 'reminder' : 'reminders'}
                </button>
              )}
            </div>
            <div className="relative overflow-x-auto">
              <table className="min-w-full text-sm">
                <thead className={table.head}>
                  <tr>
                    <th className={`${table.th} w-10`}>
                      <input type="checkbox" className="h-4 w-4 rounded border-gray-300 accent-purple-700 text-purple-700 focus:ring-purple-500" aria-label="Choose every family"
                        checked={allPicked} disabled={selectable.length === 0}
                        onChange={() => { setPicked(allPicked ? new Set() : new Set(selectable.map((r) => r.personId))); setConfirming(false); }} />
                    </th>
                    <th className={table.th}>Family</th>
                    <th className={table.th}>Email</th>
                    <th className={`${table.th} text-right`}>Balance due</th>
                    <th className={table.th}>Last reminded</th>
                  </tr>
                </thead>
                <tbody className={table.body}>
                  {isLoading && <tr><td colSpan={5} className={table.empty}>Loading…</td></tr>}
                  {!isLoading && rows.length === 0 && (
                    <tr><td colSpan={5} className={table.empty}>
                      <div className="font-medium text-gray-900">No family has a balance due</div>
                      <div className="mt-1">There is nobody to remind for this year.</div>
                    </td></tr>
                  )}
                  {rows.map((r) => (
                    <tr key={r.personId} className={table.row}>
                      <td className={table.td}>
                        <input type="checkbox" className="h-4 w-4 rounded border-gray-300 accent-purple-700 text-purple-700 focus:ring-purple-500 disabled:opacity-40"
                          aria-label={`Remind ${r.name}`} checked={picked.has(r.personId)} disabled={!canReceive(r)} onChange={() => toggle(r.personId)} />
                      </td>
                      <td className={table.td}>
                        <div className="flex items-center gap-3">
                          <Avatar name={r.name} />
                          <div className="min-w-0">
                            <Link to={`/admin/finance/fmb/family/${r.personId}?year=${yearId}`} className="font-medium text-gray-900 hover:text-purple-800 hover:underline">{r.name}</Link>
                            <div className="text-xs tabular-nums text-gray-500">ITS {r.itsNumber}</div>
                          </div>
                        </div>
                      </td>
                      <td className={`${table.td} text-gray-600`}>{r.email ?? <span className="text-amber-700">No email address</span>}</td>
                      <td className={`${table.td} text-right tabular-nums`}>
                        <span className="font-semibold text-gray-900">{money(r.due)}</span>
                        {r.checksHeld > 0 && <div className="whitespace-nowrap text-xs text-gray-500">{money(r.checksHeld)} in checks held</div>}
                      </td>
                      <td className={`${table.td} whitespace-nowrap text-gray-600`}>
                        {r.lastRemindedAt
                          ? <>{whenText(r.lastRemindedAt)}{r.timesReminded > 1 && <span className="ml-1.5 text-xs text-gray-400">({r.timesReminded} times)</span>}</>
                          : <span className="text-gray-400">Never</span>}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>
        </div>
      )}
    </FinanceShell>
  );
}
