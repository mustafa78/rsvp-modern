import { ReactNode, useMemo, useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { api } from '../../../api/client';
import { FamiliesResponse, PostDatedCheck, money, todayIso, useFmb } from '../../../lib/finance';
import { errMsg } from '../../../lib/webinars';
import FinanceShell from './FinanceShell';
import { FamilyPicker } from './FmbContributions';
import { CheckForm, CheckTable, isReady, useChecksRefresh } from './checks';
import { PayTarget } from './payments';
import { BankIcon, CalendarIcon, ClockIcon, Notice, PlusIcon, SearchIcon, Segmented, btn, card, field, label, table } from './ui';

type View = 'HELD' | 'DONE';

const sum = (list: PostDatedCheck[]) => list.reduce((total, c) => total + c.amount, 0);
const monthText = (iso: string) => {
  const [y, m] = iso.split('-').map(Number);
  return new Date(y, m - 1, 1).toLocaleDateString('en-US', { month: 'long', year: 'numeric' });
};

/**
 * The treasurer's list of post-dated checks, in the order they need attention: ready to deposit
 * first, then the coming week, then later months. Deposited, returned and cancelled checks are
 * kept under "Done".
 */
export default function FmbChecks() {
  const fmb = useFmb();
  const yearId = fmb.year?.id;
  const today = todayIso();
  const refresh = useChecksRefresh(yearId);
  const [view, setView] = useState<View>('HELD');
  const [search, setSearch] = useState('');
  const [picked, setPicked] = useState<Set<number>>(new Set());
  const [depositedOn, setDepositedOn] = useState(today);
  const [adding, setAdding] = useState(false);
  const [familyId, setFamilyId] = useState<number | null>(null);
  const [saved, setSaved] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  const open = fmb.year?.status === 'OPEN';
  const canAct = !!fmb.department?.canCollect && open;

  const list = useQuery<PostDatedCheck[]>({
    queryKey: ['finance-checks', yearId],
    queryFn: async () => (await api.get(`/finance/FMB/years/${yearId}/checks`)).data,
    enabled: !!yearId,
  });
  const families = useQuery<FamiliesResponse>({
    queryKey: ['finance-families', yearId],
    queryFn: async () => (await api.get(`/finance/FMB/years/${yearId}/families`)).data,
    enabled: !!yearId && adding,
  });

  const all = list.data ?? [];
  const term = search.trim().toLowerCase();
  const shown = useMemo(() => all.filter((c) =>
    term === '' || c.name.toLowerCase().includes(term) || c.itsNumber.startsWith(term) || (c.checkNumber ?? '').toLowerCase().includes(term)),
  [all, term]);

  const weekEnd = addDays(today, 7);
  const held = all.filter((c) => c.status === 'HELD');
  const readyAll = held.filter((c) => isReady(c, today));
  const soonAll = held.filter((c) => c.checkDate > today && c.checkDate <= weekEnd);
  const depositedAll = all.filter((c) => c.status === 'DEPOSITED');

  const ready = shown.filter((c) => isReady(c, today));
  const soon = shown.filter((c) => c.status === 'HELD' && c.checkDate > today && c.checkDate <= weekEnd);
  const later = shown.filter((c) => c.status === 'HELD' && c.checkDate > weekEnd);
  const done = shown.filter((c) => c.status !== 'HELD').sort((a, b) => (b.depositedOn ?? b.checkDate).localeCompare(a.depositedOn ?? a.checkDate));
  const laterByMonth = useMemo(() => {
    const groups = new Map<string, PostDatedCheck[]>();
    for (const c of later) {
      const key = c.checkDate.slice(0, 7);
      groups.set(key, [...(groups.get(key) ?? []), c]);
    }
    return [...groups.entries()];
  }, [later]);

  const chosen = ready.filter((c) => picked.has(c.id));
  const deposit = useMutation({
    mutationFn: async () => api.post('/finance/FMB/checks/deposit', { ids: chosen.map((c) => c.id), depositedOn }),
    onSuccess: () => {
      setSaved(`${chosen.length} ${chosen.length === 1 ? 'check' : 'checks'} marked as deposited, ${money(sum(chosen))} in all. The payments have been recorded.`);
      setPicked(new Set()); setError(null); refresh();
    },
    onError: (e) => setError(errMsg(e)),
  });

  const family = families.data?.families.find((f) => f.personId === familyId) ?? null;
  const targets: PayTarget[] = family ? [
    { key: 'takhmeen', kind: 'TAKHMEEN', label: 'Takhmeen', balance: Math.max(0, (family.takhmeen?.amount ?? 0) - family.takhmeenPaid) },
    { key: 'zabihat', kind: 'ZABIHAT', label: 'Zabihat', balance: Math.max(0, (family.zabihat?.amount ?? 0) - family.zabihatPaid) },
  ] : [];

  return (
    <FinanceShell fmb={fmb} title="Post-dated checks" subtitle="Checks families have given for a later date, and which ones are ready to take to the bank.">
      <div className="space-y-5">
        {list.error && <Notice tone="error">{errMsg(list.error)}</Notice>}
        {fmb.department?.canCollect && !open && <Notice tone="warn">This year is not open, so checks cannot be added or marked as deposited.</Notice>}

        <section className={`${card} grid grid-cols-2 divide-gray-100 lg:grid-cols-4 lg:divide-x`} aria-label="Post-dated checks at a glance">
          <Stat icon={<BankIcon className="h-4 w-4" />} label="Ready to deposit" count={readyAll.length} amount={sum(readyAll)} urgent={readyAll.length > 0} />
          <Stat icon={<ClockIcon className="h-4 w-4" />} label="Next 7 days" count={soonAll.length} amount={sum(soonAll)} />
          <Stat icon={<CalendarIcon className="h-4 w-4" />} label="All checks held" count={held.length} amount={sum(held)} />
          <Stat label="Deposited this year" count={depositedAll.length} amount={sum(depositedAll)} />
        </section>

        <div className="flex flex-wrap items-center justify-between gap-3">
          <Segmented<View> label="Which checks to show" value={view} onChange={setView} options={[
            { value: 'HELD', label: 'Held', count: list.data ? held.length : undefined },
            { value: 'DONE', label: 'Done', count: list.data ? all.length - held.length : undefined },
          ]} />
          <div className="flex flex-1 flex-wrap items-center justify-end gap-2">
            <div className="relative w-full sm:w-72">
              <SearchIcon className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-gray-400" />
              <input type="search" className={`${field} pl-9`} placeholder="Search name, ITS or check number" value={search}
                onChange={(e) => setSearch(e.target.value)} aria-label="Search checks" />
            </div>
            {canAct && !adding && (
              <button type="button" className={btn.primary} onClick={() => { setAdding(true); setSaved(null); }}><PlusIcon /> Add post-dated checks</button>
            )}
          </div>
        </div>

        {saved && <Notice tone="success">{saved}</Notice>}

        {adding && canAct && (
          <section className={`${card} overflow-hidden`}>
            <div className="border-b border-gray-100 px-5 py-4 sm:px-6">
              <h2 className="font-semibold text-gray-900">Add post-dated checks</h2>
              <p className="mt-0.5 text-sm text-gray-500">Choose the family, then enter each check they have given.</p>
            </div>
            <div className="space-y-5 px-5 py-5 sm:px-6">
              <div className="max-w-xl">
                <span className={label}>Family</span>
                <div className="mt-1.5">
                  <FamilyPicker families={families.data?.families ?? []} chosen={family} onPick={setFamilyId} />
                </div>
              </div>
              {family ? (
                <CheckForm key={family.personId} yearId={yearId!} personId={family.personId} targets={targets}
                  onCancel={() => { setAdding(false); setFamilyId(null); }}
                  onSaved={(count, total) => {
                    setSaved(`${count} ${count === 1 ? 'check' : 'checks'} from ${family.name} saved, ${money(total)} in all.`);
                    setAdding(false); setFamilyId(null); setView('HELD'); refresh();
                  }} />
              ) : (
                <div className="flex items-center justify-between gap-3">
                  <p className="text-xs text-gray-500">For a Fateha thaali or hoob entry, add the check from the family's own account page.</p>
                  <button type="button" className={btn.secondary} onClick={() => setAdding(false)}>Cancel</button>
                </div>
              )}
            </div>
          </section>
        )}

        {list.isLoading && <div className={`${card} h-40 animate-pulse bg-gray-100`} aria-busy="true" />}

        {list.data && view === 'HELD' && (
          <>
            <section className={`${table.wrap} ${ready.length > 0 ? 'border-amber-200 ring-1 ring-amber-100' : ''}`}>
              <SectionHead title="Ready to deposit" count={ready.length} amount={sum(ready)} tone={ready.length > 0 ? 'amber' : 'gray'}
                hint="The date on these checks is today or earlier." />
              <CheckTable checks={ready} yearId={yearId} canAct={canAct} picked={picked} onPick={setPicked}
                emptyText={term ? 'No ready check matches the search.' : 'Nothing to take to the bank today.'} />
              {canAct && ready.length > 0 && (
                <div className="flex flex-wrap items-center justify-between gap-3 border-t border-gray-200 bg-gray-50/80 px-5 py-3">
                  <div className="text-sm text-gray-600">
                    {chosen.length === 0
                      ? 'Tick the checks you have deposited to mark them together.'
                      : <><span className="font-semibold text-gray-900">{chosen.length}</span> selected · <span className="font-semibold tabular-nums text-gray-900">{money(sum(chosen))}</span></>}
                    {error && <span className="ml-3 text-red-700" role="alert">{error}</span>}
                  </div>
                  <div className="flex flex-wrap items-center gap-2">
                    <label htmlFor="deposited-on" className="text-sm text-gray-600">Deposited on</label>
                    <input id="deposited-on" type="date" className="h-10 rounded-lg border border-gray-300 bg-white px-2.5 text-sm tabular-nums text-gray-900 focus:border-purple-500 focus:outline-none focus:ring-2 focus:ring-purple-100" value={depositedOn} max={today} onChange={(e) => setDepositedOn(e.target.value)} />
                    <button type="button" className={btn.primary} disabled={chosen.length === 0 || !depositedOn || deposit.isPending} onClick={() => deposit.mutate()}>
                      {deposit.isPending ? 'Saving…' : chosen.length > 1 ? `Mark ${chosen.length} deposited` : 'Mark deposited'}
                    </button>
                  </div>
                </div>
              )}
            </section>

            <section className={table.wrap}>
              <SectionHead title="Next 7 days" count={soon.length} amount={sum(soon)} hint="Coming up this week." />
              <CheckTable checks={soon} yearId={yearId} canAct={canAct} emptyText={term ? 'No check this week matches the search.' : 'No checks fall due in the next 7 days.'} />
            </section>

            {laterByMonth.map(([month, checks]) => (
              <section key={month} className={table.wrap}>
                <SectionHead title={monthText(`${month}-01`)} count={checks.length} amount={sum(checks)} />
                <CheckTable checks={checks} yearId={yearId} canAct={canAct} emptyText="" />
              </section>
            ))}

            {all.length === 0 && (
              <div className={`${card} px-6 py-12 text-center`}>
                <p className="font-semibold text-gray-900">No post-dated checks have been recorded for this year</p>
                <p className="mt-1 text-sm text-gray-500">
                  {canAct ? 'When a family gives checks dated for later, add them here. You will be reminded when each one can be deposited.'
                    : 'The treasurer adds these when a family hands over checks dated for later.'}
                </p>
              </div>
            )}
          </>
        )}

        {list.data && view === 'DONE' && (
          <section className={table.wrap}>
            <SectionHead title="Deposited, returned and cancelled" count={done.length} hint="Newest first." />
            <CheckTable checks={done} yearId={yearId} canAct={canAct} emptyText={term ? 'No finished check matches the search.' : 'No check has been deposited yet.'} />
          </section>
        )}
      </div>
    </FinanceShell>
  );
}

function addDays(iso: string, days: number): string {
  const [y, m, d] = iso.split('-').map(Number);
  const date = new Date(y, m - 1, d + days);
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`;
}

function Stat({ icon, label: text, count, amount, urgent }: { icon?: ReactNode; label: string; count: number; amount: number; urgent?: boolean }) {
  return (
    <div className="px-5 py-4">
      <div className={`flex items-center gap-1.5 text-xs font-medium uppercase tracking-wide ${urgent ? 'text-amber-700' : 'text-gray-500'}`}>{icon}{text}</div>
      <div className="mt-1 flex items-baseline gap-1.5">
        <span className={`text-2xl font-semibold tracking-tight tabular-nums ${urgent ? 'text-amber-700' : 'text-gray-900'}`}>{money(amount)}</span>
      </div>
      <div className="mt-0.5 text-xs text-gray-500">{count} {count === 1 ? 'check' : 'checks'}</div>
    </div>
  );
}

function SectionHead({ title, count, amount, hint, tone = 'gray' }: { title: string; count: number; amount?: number; hint?: string; tone?: 'amber' | 'gray' }) {
  return (
    <div className={`flex flex-wrap items-center justify-between gap-2 border-b px-5 py-3.5 sm:px-6 ${tone === 'amber' ? 'border-amber-200 bg-amber-50/70' : 'border-gray-100'}`}>
      <div className="flex items-baseline gap-2">
        <h2 className={`font-semibold ${tone === 'amber' ? 'text-amber-900' : 'text-gray-900'}`}>{title}</h2>
        <span className={`rounded-full px-2 text-xs font-medium tabular-nums ${tone === 'amber' ? 'bg-amber-200/70 text-amber-900' : 'bg-gray-100 text-gray-600'}`}>{count}</span>
        {hint && <span className="hidden text-xs text-gray-500 sm:inline">{hint}</span>}
      </div>
      {amount !== undefined && count > 0 && <span className="text-sm font-semibold tabular-nums text-gray-900">{money(amount)}</span>}
    </div>
  );
}
