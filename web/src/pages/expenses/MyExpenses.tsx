import { ReactNode, useState } from 'react';
import { Link, useLocation } from 'react-router-dom';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { api } from '../../api/client';
import { errMsg } from '../../lib/webinars';
import { isShopper, useMine, useMyRoles, dollars } from '../../lib/expenses';
import { Notice, PlusIcon, Segmented, btn, card } from '../admin/finance/ui';
import ReceiptCard, { NotAllowed } from './ReceiptCard';

/** A shopper's receipts and what they are owed. Phone first. */
export default function MyExpenses() {
  const { roles, isLoading: rolesLoading } = useMyRoles();
  const allowed = isShopper(roles);
  const mine = useMine(allowed);
  const qc = useQueryClient();
  const location = useLocation();
  const saved = (location.state as { saved?: string } | null)?.saved ?? null;
  const [view, setView] = useState<'open' | 'paid'>('open');
  const [error, setError] = useState<string | null>(null);

  const withdraw = useMutation({
    mutationFn: async (id: number) => api.delete(`/expenses/receipts/${id}`),
    onSuccess: () => {
      setError(null);
      qc.invalidateQueries({ queryKey: ['expenses-mine'] });
      qc.invalidateQueries({ queryKey: ['expenses-team'] });
    },
    onError: (e) => setError(errMsg(e)),
  });

  if (rolesLoading) return <Page><div className={`${card} h-40 animate-pulse bg-gray-100`} aria-busy="true" /></Page>;
  if (!allowed) return <Page><NotAllowed title="My expenses">Only shoppers can use My expenses.</NotAllowed></Page>;

  const data = mine.data;
  const owed = data ? data.waiting + data.approved : 0;
  const list = view === 'open' ? data?.open ?? [] : data?.done ?? [];

  return (
    <Page>
      <header>
        <h1 className="text-2xl font-bold tracking-tight text-gray-900">My expenses</h1>
        <p className="mt-1 text-sm text-gray-500">Receipts you paid for, and what you are owed.</p>
      </header>

      {saved && !withdraw.isSuccess && <Notice tone="success">{saved}</Notice>}
      {withdraw.isSuccess && <Notice tone="success">The receipt was withdrawn.</Notice>}
      {mine.error && <Notice tone="error">{errMsg(mine.error)}</Notice>}
      {error && <Notice tone="error">{error}</Notice>}

      <section className={`${card} p-4`} aria-labelledby="owed-heading">
        <h2 id="owed-heading" className="text-xs font-semibold uppercase tracking-wider text-gray-500">You are owed</h2>
        {mine.isLoading ? (
          <div className="mt-2 h-9 w-32 animate-pulse rounded bg-gray-100" aria-busy="true" />
        ) : (
          <div className="mt-1 text-3xl font-bold tabular-nums text-gray-900">{dollars(owed)}</div>
        )}
        <dl className="mt-3 grid grid-cols-2 gap-3 border-t border-gray-100 pt-3">
          <div>
            <dt className="text-xs text-gray-500">Waiting for review</dt>
            <dd className="text-base font-semibold tabular-nums text-amber-800">{dollars(data?.waiting ?? 0)}</dd>
          </div>
          <div>
            <dt className="text-xs text-gray-500">Approved, to be paid</dt>
            <dd className="text-base font-semibold tabular-nums text-emerald-800">{dollars(data?.approved ?? 0)}</dd>
          </div>
        </dl>
      </section>

      <Link to="/expenses/new" className={`${btn.primary} min-h-[48px] w-full text-base`}>
        <PlusIcon /> Add a receipt
      </Link>

      <div className="[&>div]:flex [&>div]:w-full [&_button]:min-h-[44px] [&_button]:flex-1 [&_button]:justify-center">
        <Segmented label="Which receipts" value={view} onChange={setView} options={[
          { value: 'open', label: 'Open', count: data?.open.length ?? 0 },
          { value: 'paid', label: 'Finished', count: data?.done.length ?? 0 },
        ]} />
      </div>

      {mine.isLoading && <div className={`${card} h-40 animate-pulse bg-gray-100`} aria-busy="true" />}
      {data && list.length === 0 && (
        <p className={`${card} px-4 py-10 text-center text-sm text-gray-500`}>
          {view === 'open' ? 'No open receipts. Add one after your next shop.' : 'Nothing finished yet.'}
        </p>
      )}
      <div className="space-y-3">
        {list.map((r) => (
          <ReceiptCard key={r.id} receipt={r} onWithdraw={() => withdraw.mutate(r.id)}
            withdrawing={withdraw.isPending && withdraw.variables === r.id} />
        ))}
      </div>
    </Page>
  );
}

function Page({ children }: { children: ReactNode }) {
  return <div className="mx-auto w-full max-w-lg space-y-4 px-4 py-5">{children}</div>;
}
