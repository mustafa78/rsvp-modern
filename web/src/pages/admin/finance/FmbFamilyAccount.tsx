import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '../../../api/client';
import { FamilyAccount, Pledge, STATUS_TEXT, STATUS_TONE, money, todayIso, unitsText, useFmb } from '../../../lib/finance';
import { errMsg } from '../../../lib/webinars';
import FinanceShell from './FinanceShell';
import { CheckForm, CheckTable, isReady } from './checks';
import { PayTarget, PaymentForm, PaymentHistory } from './payments';
import { Avatar, Notice, ProgressBar, StatusPill, btn, card, dateText, table } from './ui';

/** Everything for one family in a year: what was pledged, what has come in, and what is still due. */
export default function FmbFamilyAccount() {
  const fmb = useFmb();
  const qc = useQueryClient();
  const personId = Number(useParams().personId);
  const yearId = fmb.year?.id;
  const [saved, setSaved] = useState<string | null>(null);
  const [addingChecks, setAddingChecks] = useState(false);

  const { data, isLoading, error } = useQuery<FamilyAccount>({
    queryKey: ['finance-account', yearId, personId],
    queryFn: async () => (await api.get(`/finance/FMB/years/${yearId}/families/${personId}`)).data,
    enabled: !!yearId && personId > 0,
  });

  const refresh = () => {
    qc.invalidateQueries({ queryKey: ['finance-account', yearId, personId] });
    qc.invalidateQueries({ queryKey: ['finance-families', yearId] });
    qc.invalidateQueries({ queryKey: ['finance-contributions', yearId] });
    qc.invalidateQueries({ queryKey: ['finance-summary', yearId] });
    qc.invalidateQueries({ queryKey: ['finance-checks', yearId] });
    qc.invalidateQueries({ queryKey: ['finance-checks-due'] });
  };

  const open = fmb.year?.status === 'OPEN';
  const canCollect = !!fmb.department?.canCollect && open;
  const q = yearId ? `?year=${yearId}` : '';

  const targets: PayTarget[] = data ? [
    { key: 'takhmeen', kind: 'TAKHMEEN', label: 'Takhmeen', balance: data.takhmeenBalance },
    { key: 'zabihat', kind: 'ZABIHAT', label: 'Zabihat', balance: data.zabihatBalance },
    ...data.contributions.filter((c) => c.balance > 0).map((c): PayTarget => ({
      key: `c${c.id}`, kind: 'OTHER', contributionId: c.id, label: `${c.typeName} · ${dateText(c.forDate)}`, balance: c.balance,
    })),
  ] : [];
  const heldChecks = (data?.checks ?? []).filter((c) => c.status === 'HELD');
  const held = heldChecks.reduce((s, c) => s + c.amount, 0);
  const readyChecks = heldChecks.filter((c) => isReady(c, todayIso()));
  const due = data
    ? Math.max(0, data.takhmeenBalance) + Math.max(0, data.zabihatBalance) + data.contributions.reduce((s, c) => s + Math.max(0, c.balance), 0)
    : 0;

  return (
    <FinanceShell fmb={fmb} title="Family account" subtitle="What this family pledged for the year, what has been received, and what is still due.">
      <div className="space-y-5">
        <Link to={`/admin/finance/fmb${q}`} className={btn.quiet}>← Takhmeen list</Link>
        {error && <Notice tone="error">{errMsg(error)}</Notice>}
        {isLoading && <div className={`${card} h-40 animate-pulse bg-gray-100`} aria-busy="true" />}

        {data && (
          <>
            <section className={`${card} flex flex-wrap items-center justify-between gap-4 px-5 py-5 sm:px-6`}>
              <div className="flex min-w-0 items-center gap-4">
                <Avatar name={data.name} size="lg" />
                <div className="min-w-0">
                  <h2 className="truncate text-xl font-semibold tracking-tight text-gray-900">{data.name}</h2>
                  <div className="mt-0.5 flex flex-wrap items-center gap-2 text-sm text-gray-500">
                    <span className="tabular-nums">ITS {data.itsNumber}</span>
                    <StatusPill tone={STATUS_TONE[data.status]}>{STATUS_TEXT[data.status]}</StatusPill>
                  </div>
                </div>
              </div>
              <div className="text-right">
                <div className="text-xs font-semibold uppercase tracking-wider text-gray-500">Total due</div>
                <div className={`text-3xl font-bold tracking-tight tabular-nums ${due > 0 ? 'text-gray-900' : 'text-emerald-700'}`}>{money(due)}</div>
                {data.contributions.some((c) => c.balance > 0) && <div className="text-xs text-gray-500">including Fateha thaali and hoob</div>}
                {held > 0 && (
                  <div className="mt-1 text-xs text-gray-500">
                    <span className="font-semibold tabular-nums text-purple-800">{money(held)}</span> held in post-dated checks
                    {due > held && <> · <span className="font-semibold tabular-nums text-gray-900">{money(due - held)}</span> not covered</>}
                  </div>
                )}
              </div>
            </section>

            <div className="grid grid-cols-1 gap-5 md:grid-cols-2">
              <PledgeCard title="Takhmeen" pledge={data.takhmeen} paid={data.takhmeenPaid} balance={data.takhmeenBalance}
                emptyText="Takhmeen has not been done for this family yet."
                action={fmb.department?.canPledge && open
                  ? <Link className={btn.quiet} to={`/admin/finance/fmb/entry?year=${yearId}&family=${data.personId}`}>{data.takhmeen ? 'Change' : 'Record takhmeen'}</Link>
                  : null} />
              <PledgeCard title="Zabihat" pledge={data.zabihat} paid={data.zabihatPaid} balance={data.zabihatBalance}
                emptyText="No Zabihat recorded for this year." action={null} />
            </div>

            {saved && <Notice tone="success">{saved}</Notice>}
            {readyChecks.length > 0 && (
              <Notice tone="warn" title={readyChecks.length === 1 ? 'A check from this family is ready to deposit' : `${readyChecks.length} checks from this family are ready to deposit`}>
                Mark {readyChecks.length === 1 ? 'it' : 'them'} as deposited below once {readyChecks.length === 1 ? 'it has' : 'they have'} gone to the bank.
              </Notice>
            )}

            {canCollect && (
              <section className={`${card} overflow-hidden`}>
                <div className="border-b border-gray-100 px-5 py-4 sm:px-6">
                  <h2 className="font-semibold text-gray-900">Record a payment</h2>
                  <p className="mt-0.5 text-sm text-gray-500">One check can cover takhmeen and Zabihat: enter an amount against each.</p>
                </div>
                <div className="px-5 py-5 sm:px-6">
                  <PaymentForm yearId={yearId!} personId={data.personId} targets={targets}
                    onSaved={(total) => { setSaved(`Payment of ${money(total)} recorded.`); refresh(); }} />
                </div>
              </section>
            )}
            {fmb.department?.canCollect && !open && (
              <Notice tone="warn">This year is not open, so payments cannot be recorded or voided.</Notice>
            )}

            {(data.checks.length > 0 || canCollect) && (
              <section className={table.wrap}>
                <div className="flex flex-wrap items-center justify-between gap-2 border-b border-gray-100 px-5 py-4 sm:px-6">
                  <div>
                    <h2 className="font-semibold text-gray-900">Post-dated checks</h2>
                    <p className="mt-0.5 text-sm text-gray-500">Checks given now for a later date. Each one counts as paid once it is deposited.</p>
                  </div>
                  {canCollect && !addingChecks && (
                    <button type="button" className={btn.secondary} onClick={() => { setAddingChecks(true); setSaved(null); }}>Add post-dated checks</button>
                  )}
                </div>
                {addingChecks && canCollect && (
                  <div className="border-b border-gray-100 px-5 py-5 sm:px-6">
                    <CheckForm yearId={yearId!} personId={data.personId} targets={targets} onCancel={() => setAddingChecks(false)}
                      onSaved={(count, total) => {
                        setSaved(`${count} post-dated ${count === 1 ? 'check' : 'checks'} saved, ${money(total)} in all.`);
                        setAddingChecks(false); refresh();
                      }} />
                  </div>
                )}
                <CheckTable checks={data.checks} yearId={yearId} canAct={canCollect} showFamily={false}
                  emptyText="No post-dated checks from this family." />
              </section>
            )}

            <section className={table.wrap}>
              <div className="border-b border-gray-100 px-5 py-4 sm:px-6">
                <h2 className="font-semibold text-gray-900">Payments</h2>
              </div>
              <PaymentHistory payments={data.payments} canVoid={canCollect} onChanged={() => { setSaved('Payment voided.'); refresh(); }} />
            </section>

            {data.contributions.length > 0 && (
              <section className={table.wrap}>
                <div className="flex flex-wrap items-center justify-between gap-2 border-b border-gray-100 px-5 py-4 sm:px-6">
                  <h2 className="font-semibold text-gray-900">Fateha thaali and hoob</h2>
                  <Link to={`/admin/finance/fmb/contributions${q}`} className={btn.quiet}>See all</Link>
                </div>
                <div className="relative overflow-x-auto">
                  <table className="min-w-full text-sm">
                    <thead className={table.head}>
                      <tr>
                        <th className={table.th}>For</th><th className={table.th}>Date</th>
                        <th className={`${table.th} text-right`}>Amount</th><th className={`${table.th} text-right`}>Paid</th>
                        <th className={`${table.th} text-right`}>Balance</th><th className={table.th}>Status</th>
                      </tr>
                    </thead>
                    <tbody className={table.body}>
                      {data.contributions.map((c) => (
                        <tr key={c.id} className={table.row}>
                          <td className={`${table.td} min-w-[12rem] font-medium text-gray-900`}>{c.typeName}</td>
                          <td className={`${table.td} whitespace-nowrap tabular-nums text-gray-600`}>{dateText(c.forDate)}</td>
                          <td className={`${table.td} text-right tabular-nums`}>{money(c.amount)}</td>
                          <td className={`${table.td} text-right tabular-nums`}>{money(c.paid)}</td>
                          <td className={`${table.td} text-right font-semibold tabular-nums`}>{money(c.balance)}</td>
                          <td className={table.td}><StatusPill tone={STATUS_TONE[c.status]}>{STATUS_TEXT[c.status]}</StatusPill></td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </section>
            )}
          </>
        )}
      </div>
    </FinanceShell>
  );
}

function PledgeCard({ title, pledge, paid, balance, emptyText, action }: {
  title: string; pledge: Pledge | null; paid: number; balance: number; emptyText: string; action: React.ReactNode;
}) {
  return (
    <section className={`${card} p-5 sm:p-6`}>
      <div className="flex items-center justify-between gap-2">
        <h2 className="text-xs font-semibold uppercase tracking-wider text-gray-500">{title}</h2>
        {action}
      </div>
      {!pledge && paid === 0 ? (
        <p className="mt-3 text-sm text-gray-500">{emptyText}</p>
      ) : (
        <>
          <div className="mt-2 flex items-baseline gap-2">
            <span className="text-3xl font-bold tracking-tight tabular-nums text-gray-900">{money(pledge?.amount ?? 0)}</span>
            {pledge && title === 'Takhmeen' && (
              <span className="text-sm text-gray-500">
                {pledge.units === null ? 'set amount' : `${unitsText(pledge.units)} ${pledge.units === 1 ? 'unit' : 'units'}`}
              </span>
            )}
          </div>
          {pledge?.overrideReason && <p className="mt-1 text-sm text-gray-500">{pledge.overrideReason}</p>}
          {pledge?.note && <p className="mt-1 text-sm text-gray-500">Note: {pledge.note}</p>}
          <ProgressBar done={Math.min(paid, pledge?.amount ?? 0)} total={pledge?.amount ?? 0} className="mt-4" label={`${money(paid)} of ${money(pledge?.amount ?? 0)} paid`} />
          <dl className="mt-3 grid grid-cols-2 gap-4 text-sm">
            <div>
              <dt className="text-gray-500">Paid</dt>
              <dd className="font-semibold tabular-nums text-gray-900">{money(paid)}</dd>
            </div>
            <div className="text-right">
              <dt className="text-gray-500">{balance < 0 ? 'Credit' : 'Balance'}</dt>
              <dd className={`font-semibold tabular-nums ${balance > 0 ? 'text-gray-900' : 'text-emerald-700'}`}>{money(Math.abs(balance))}</dd>
            </div>
          </dl>
        </>
      )}
    </section>
  );
}
