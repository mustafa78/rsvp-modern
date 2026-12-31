import { ReactNode, useMemo, useState } from 'react';
import { errMsg } from '../../lib/webinars';
import { LINE_TEXT, LineStatus, isShopLead, useMyRoles, useTeam } from '../../lib/expenses';
import { Notice, card, field, label } from '../admin/finance/ui';
import ReceiptCard, { NotAllowed } from './ReceiptCard';

const STATUSES = Object.keys(LINE_TEXT) as LineStatus[];

/** The shopping lead's view of every shopper's receipts. Read only. */
export default function TeamReceipts() {
  const { roles, isLoading: rolesLoading } = useMyRoles();
  const allowed = isShopLead(roles);
  const [status, setStatus] = useState<LineStatus | ''>('');
  const [shopperId, setShopperId] = useState<number | null>(null);
  const team = useTeam({ status, shopperId }, allowed);
  // Every shopper who has sent a receipt, for the filter, whatever the other filter says.
  const everyone = useTeam({}, allowed);
  const shoppers = useMemo(() => {
    const seen = new Map<number, string>();
    (everyone.data ?? []).forEach((r) => seen.set(r.shopperId, r.shopperName ?? 'Unknown'));
    return [...seen].sort((a, b) => a[1].localeCompare(b[1]));
  }, [everyone.data]);

  if (rolesLoading) return <Page><div className={`${card} h-40 animate-pulse bg-gray-100`} aria-busy="true" /></Page>;
  if (!allowed) return <Page><NotAllowed title="Team receipts">Only the shopping coordinator can see the team's receipts.</NotAllowed></Page>;

  const list = team.data ?? [];

  return (
    <Page>
      <header>
        <h1 className="text-2xl font-bold tracking-tight text-gray-900">Team receipts</h1>
        <p className="mt-1 text-sm text-gray-500">Every shopper's receipts and where each part stands. The treasurers review them.</p>
      </header>

      <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
        <div>
          <label htmlFor="team-shopper" className={label}>Shopper</label>
          <select id="team-shopper" className={`${field} mt-1`} value={shopperId ?? ''}
            onChange={(e) => setShopperId(e.target.value ? Number(e.target.value) : null)}>
            <option value="">Everyone</option>
            {shoppers.map(([id, name]) => <option key={id} value={id}>{name}</option>)}
          </select>
        </div>
        <div>
          <label htmlFor="team-status" className={label}>Status</label>
          <select id="team-status" className={`${field} mt-1`} value={status}
            onChange={(e) => setStatus(e.target.value as LineStatus | '')}>
            <option value="">Any status</option>
            {STATUSES.map((s) => <option key={s} value={s}>{LINE_TEXT[s]}</option>)}
          </select>
        </div>
      </div>

      {team.error && <Notice tone="error">{errMsg(team.error)}</Notice>}
      {team.isLoading && <div className={`${card} h-40 animate-pulse bg-gray-100`} aria-busy="true" />}
      {team.data && list.length === 0 && (
        <p className={`${card} px-4 py-10 text-center text-sm text-gray-500`}>No receipts match.</p>
      )}
      {list.length > 0 && <p className="text-sm text-gray-500" role="status">{list.length} {list.length === 1 ? 'receipt' : 'receipts'}</p>}
      <div className="grid grid-cols-1 items-start gap-3 lg:grid-cols-2">
        {list.map((r) => <ReceiptCard key={r.id} receipt={r} showShopper />)}
      </div>
    </Page>
  );
}

function Page({ children }: { children: ReactNode }) {
  return <div className="mx-auto w-full max-w-5xl space-y-4 px-4 py-5">{children}</div>;
}
