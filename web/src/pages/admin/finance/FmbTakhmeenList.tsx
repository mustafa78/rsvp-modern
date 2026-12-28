import { ReactNode, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import * as XLSX from 'xlsx';
import { api } from '../../../api/client';
import { EditIcon, ListIcon, iconAction } from '../../../components/ActionIcons';
import { FamiliesResponse, FamilyRow, STATUS_TEXT, STATUS_TONE, money, unitsText, useChecksDue, useFmb } from '../../../lib/finance';
import { errMsg } from '../../../lib/webinars';
import FinanceShell from './FinanceShell';
import { ArrowRightIcon, Avatar, BankIcon, DownloadIcon, Notice, ProgressBar, SearchIcon, Segmented, StatusPill, btn, card, field, table } from './ui';

type Filter = 'ALL' | 'DUE' | 'PAID' | 'NOT_DONE';

const matches = (filter: Filter, f: FamilyRow) =>
  filter === 'ALL' || (filter === 'DUE' ? f.balance > 0 : f.status === filter);

export default function FmbTakhmeenList() {
  const fmb = useFmb();
  const [filter, setFilter] = useState<Filter>('ALL');
  const [search, setSearch] = useState('');

  const { data, isLoading, error } = useQuery<FamiliesResponse>({
    queryKey: ['finance-families', fmb.year?.id],
    queryFn: async () => (await api.get(`/finance/FMB/years/${fmb.year!.id}/families`)).data,
    enabled: !!fmb.year,
  });

  const rows = useMemo(() => {
    const term = search.trim().toLowerCase();
    return (data?.families ?? []).filter((f) =>
      matches(filter, f) &&
      (term === '' || f.name.toLowerCase().includes(term) || f.itsNumber.startsWith(term)));
  }, [data, filter, search]);

  const exportExcel = () => {
    if (!data) return;
    const sheet = XLSX.utils.json_to_sheet(data.families.map((f) => ({
      ITS: f.itsNumber,
      Name: f.name,
      [`${data.previousYearLabel ?? 'Last year'} amount`]: f.lastYearTakhmeen?.amount ?? '',
      Units: f.takhmeen?.units ?? '',
      Takhmeen: f.takhmeen?.amount ?? '',
      Zabihat: f.zabihat?.amount ?? '',
      Paid: f.takhmeenPaid + f.zabihatPaid,
      Balance: f.balance,
      'Checks held': f.checksHeld || '',
      Status: STATUS_TEXT[f.status],
      Reason: f.takhmeen?.overrideReason ?? '',
      Note: f.takhmeen?.note ?? '',
    })));
    const book = XLSX.utils.book_new();
    XLSX.utils.book_append_sheet(book, sheet, data.year.label.slice(0, 31));
    XLSX.writeFile(book, `fmb-takhmeen-${data.year.label}.xlsx`);
  };

  const checksDue = useChecksDue(!!fmb.department);
  const canPledge = fmb.department?.canPledge && fmb.year?.status === 'OPEN';
  const totals = data?.totals;
  const shownTakhmeen = rows.reduce((sum, f) => sum + (f.takhmeen?.amount ?? 0), 0);
  const shownZabihat = rows.reduce((sum, f) => sum + (f.zabihat?.amount ?? 0), 0);
  const shownPaid = rows.reduce((sum, f) => sum + f.takhmeenPaid + f.zabihatPaid, 0);
  const shownDue = rows.reduce((sum, f) => sum + Math.max(0, f.balance), 0);
  const all = data?.families ?? [];
  const count = (filter: Filter) => (data ? all.filter((f) => matches(filter, f)).length : undefined);
  const pledged = totals ? totals.takhmeenTotal + totals.zabihatTotal : undefined;
  const q = fmb.year ? `?year=${fmb.year.id}` : '';
  const pct = totals && totals.families > 0 ? Math.round((100 * totals.done) / totals.families) : 0;

  return (
    <FinanceShell fmb={fmb} title="FMB Takhmeen" subtitle="What each family has pledged for the year, and who is still to be done.">
      <div className="space-y-5">
        {error && <Notice tone="error">{errMsg(error)}</Notice>}
        {fmb.year && fmb.year.status !== 'OPEN' && (
          <Notice tone="warn">
            {fmb.year.status === 'DRAFT'
              ? 'This year has not been opened yet, so takhmeen cannot be recorded.'
              : 'This year is closed. Figures can be viewed but not changed.'}
          </Notice>
        )}

        {checksDue && checksDue.count > 0 && (
          <Link to={`/admin/finance/fmb/checks${q}`}
            className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-amber-200 bg-amber-50 px-4 py-3 text-sm text-amber-900 transition-colors hover:bg-amber-100 focus-visible:outline focus-visible:outline-2 focus-visible:outline-purple-600">
            <span className="flex items-center gap-3">
              <BankIcon className="h-5 w-5 flex-shrink-0" />
              <span>
                <span className="font-semibold">{checksDue.count === 1 ? '1 post-dated check is' : `${checksDue.count} post-dated checks are`} ready to deposit</span>
                <span className="ml-1 tabular-nums">· {money(checksDue.amount)}</span>
              </span>
            </span>
            <span className="inline-flex items-center gap-1 font-semibold">See the checks <ArrowRightIcon /></span>
          </Link>
        )}

        <section className={`${card} grid grid-cols-2 divide-gray-100 lg:grid-cols-4 lg:divide-x`} aria-label="Totals for the year">
          <Stat label="Pledged" value={money(pledged)} emphasis>
            {totals && <div className="mt-1 text-xs tabular-nums text-gray-500">Takhmeen {money(totals.takhmeenTotal)} · Zabihat {money(totals.zabihatTotal)}</div>}
          </Stat>
          <Stat label="Received" value={money(totals?.collected)}>
            {totals && pledged !== undefined && pledged > 0 && (
              <div className="mt-2 flex items-center gap-2">
                <ProgressBar done={totals.collected} total={pledged} className="flex-1" label={`${money(totals.collected)} of ${money(pledged)} received`} />
                <span className="text-xs font-medium tabular-nums text-gray-500">{Math.min(100, Math.round((100 * totals.collected) / pledged))}%</span>
              </div>
            )}
          </Stat>
          <Stat label="Still due" value={money(totals?.outstanding)}>
            {totals && totals.checksHeld > 0 && (
              <div className="mt-1 text-xs tabular-nums text-gray-500">{money(totals.checksHeld)} of it held in post-dated checks</div>
            )}
          </Stat>
          <Stat label="Families done" value={totals ? `${totals.done}` : '–'} suffix={totals ? `of ${totals.families}` : undefined}>
            {totals && (
              <div className="mt-2 flex items-center gap-2">
                <ProgressBar done={totals.done} total={totals.families} className="flex-1" />
                <span className="text-xs font-medium tabular-nums text-gray-500">{pct}%</span>
              </div>
            )}
          </Stat>
        </section>

        <div className="flex flex-wrap items-center justify-between gap-3">
          <Segmented<Filter> label="Show families" value={filter} onChange={setFilter} options={[
            { value: 'ALL', label: 'All', count: count('ALL') },
            { value: 'DUE', label: 'Balance due', count: count('DUE') },
            { value: 'PAID', label: 'Paid', count: count('PAID') },
            { value: 'NOT_DONE', label: 'Not done yet', count: count('NOT_DONE') },
          ]} />
          <div className="flex flex-1 flex-wrap items-center justify-end gap-2">
            <div className="relative w-full sm:w-64">
              <SearchIcon className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-gray-400" />
              <input id="takhmeen-search" type="search" className={`${field} pl-9`} placeholder="Search name or ITS" value={search}
                onChange={(e) => setSearch(e.target.value)} aria-label="Search families" />
            </div>
            <button type="button" onClick={exportExcel} disabled={!data} className={btn.secondary}>
              <DownloadIcon /> Export to Excel
            </button>
          </div>
        </div>

        <div className={table.wrap}>
          <div className="relative overflow-x-auto">
            <table className="min-w-full text-sm">
              <thead className={table.head}>
                <tr>
                  <th className={table.th}>Family</th>
                  <th className={`${table.th} hidden text-right xl:table-cell`}>{data?.previousYearLabel ?? 'Last year'}</th>
                  <th className={`${table.th} text-right`}>Units</th>
                  <th className={`${table.th} text-right`}>Takhmeen</th>
                  <th className={`${table.th} text-right`}>Zabihat</th>
                  <th className={`${table.th} text-right`}>Paid</th>
                  <th className={`${table.th} text-right`}>Balance</th>
                  <th className={table.th}>Status</th>
                  <th className={`${table.th} text-right`}><span className="sr-only">Actions</span></th>
                </tr>
              </thead>
              <tbody className={table.body}>
                {isLoading && <tr><td colSpan={9} className={table.empty}>Loading families…</td></tr>}
                {!isLoading && rows.length === 0 && (
                  <tr><td colSpan={9} className={table.empty}>
                    <div className="font-medium text-gray-900">No families match</div>
                    <div className="mt-1">Try a different name or ITS number, or change the filter.</div>
                  </td></tr>
                )}
                {rows.map((f) => (
                  <tr key={f.personId} className={table.row}>
                    <td className={table.td}>
                      <div className="flex items-center gap-3">
                        <Avatar name={f.name} />
                        <div className="min-w-0">
                          <Link to={`/admin/finance/fmb/family/${f.personId}${q}`} className="font-medium text-gray-900 hover:text-purple-800 hover:underline">{f.name}</Link>
                          <div className="text-xs tabular-nums text-gray-500">
                            ITS {f.itsNumber}{!f.active && <span className="text-amber-700"> · no longer an active head of family</span>}
                          </div>
                        </div>
                      </div>
                    </td>
                    <td className={`${table.td} hidden text-right tabular-nums text-gray-500 xl:table-cell`}>{f.lastYearTakhmeen ? money(f.lastYearTakhmeen.amount) : '–'}</td>
                    <td className={`${table.td} text-right tabular-nums text-gray-700`}>{f.takhmeen ? unitsText(f.takhmeen.units) : '–'}</td>
                    <td className={`${table.td} text-right tabular-nums`}>
                      <span className={f.takhmeen ? 'font-semibold text-gray-900' : 'text-gray-400'}>{f.takhmeen ? money(f.takhmeen.amount) : '–'}</span>
                      {f.takhmeen?.overrideReason && (
                        <div className="ml-auto max-w-[16rem] truncate text-xs text-gray-500" title={f.takhmeen.overrideReason}>{f.takhmeen.overrideReason}</div>
                      )}
                    </td>
                    <td className={`${table.td} text-right tabular-nums ${f.zabihat ? 'text-gray-700' : 'text-gray-400'}`}>{f.zabihat ? money(f.zabihat.amount) : '–'}</td>
                    <td className={`${table.td} text-right tabular-nums ${paidOf(f) > 0 ? 'text-gray-700' : 'text-gray-400'}`}>{paidOf(f) > 0 ? money(paidOf(f)) : '–'}</td>
                    <td className={`${table.td} text-right tabular-nums`}>
                      {f.balance > 0 ? <span className="font-semibold text-gray-900">{money(f.balance)}</span>
                        : f.balance < 0 ? <span className="whitespace-nowrap text-emerald-700" title="Paid more than pledged">{money(-f.balance)} credit</span>
                        : <span className="text-gray-400">–</span>}
                      {f.checksHeld > 0 && (
                        <div className="whitespace-nowrap text-xs text-purple-700" title="Post-dated checks held for this family. Not yet counted as paid.">{money(f.checksHeld)} in checks held</div>
                      )}
                    </td>
                    <td className={table.td}><StatusPill tone={STATUS_TONE[f.status]}>{STATUS_TEXT[f.status]}</StatusPill></td>
                    <td className="px-4 py-2">
                      <div className="flex items-center justify-end gap-1">
                        <Link className={iconAction('purple')} to={`/admin/finance/fmb/family/${f.personId}${q}`}
                          title={`Open the account for ${f.name}`} aria-label={`Open the account for ${f.name}`}>
                          <ListIcon />
                        </Link>
                        {canPledge && (
                          <Link className={iconAction('purple')} to={`/admin/finance/fmb/entry?year=${fmb.year!.id}&family=${f.personId}`}
                            title={f.takhmeen ? `Change takhmeen for ${f.name}` : `Record takhmeen for ${f.name}`}
                            aria-label={f.takhmeen ? `Change takhmeen for ${f.name}` : `Record takhmeen for ${f.name}`}>
                            <EditIcon />
                          </Link>
                        )}
                      </div>
                    </td>
                  </tr>
                ))}
              </tbody>
              {rows.length > 0 && (
                <tfoot className="border-t border-gray-200 bg-gray-50/80 text-sm">
                  <tr>
                    <td className={`${table.td} font-medium text-gray-600 xl:hidden`} colSpan={2}>
                      {rows.length === data?.families.length ? `All ${rows.length} families` : `${rows.length} of ${data?.families.length} families shown`}
                    </td>
                    <td className={`${table.td} hidden font-medium text-gray-600 xl:table-cell`} colSpan={3}>
                      {rows.length === data?.families.length ? `All ${rows.length} families` : `${rows.length} of ${data?.families.length} families shown`}
                    </td>
                    <td className={`${table.td} text-right font-semibold tabular-nums text-gray-900`}>{money(shownTakhmeen)}</td>
                    <td className={`${table.td} text-right font-semibold tabular-nums text-gray-900`}>{money(shownZabihat)}</td>
                    <td className={`${table.td} text-right font-semibold tabular-nums text-gray-900`}>{money(shownPaid)}</td>
                    <td className={`${table.td} text-right font-semibold tabular-nums text-gray-900`}>{money(shownDue)}</td>
                    <td className={table.td} colSpan={2} />
                  </tr>
                </tfoot>
              )}
            </table>
          </div>
        </div>
        <p className="text-xs text-gray-500">Select a family's name to see its payments{fmb.department?.canCollect ? ' or record one' : ''}.</p>
      </div>
    </FinanceShell>
  );
}

const paidOf = (f: FamilyRow) => f.takhmeenPaid + f.zabihatPaid;

function Stat({ label, value, suffix, emphasis, children }: { label: string; value: string; suffix?: string; emphasis?: boolean; children?: ReactNode }) {
  return (
    <div className="px-5 py-4">
      <div className="text-xs font-medium uppercase tracking-wide text-gray-500">{label}</div>
      <div className="mt-1 flex items-baseline gap-1.5">
        <span className={`text-2xl font-semibold tracking-tight tabular-nums ${emphasis ? 'text-purple-800' : 'text-gray-900'}`}>{value}</span>
        {suffix && <span className="text-sm text-gray-500">{suffix}</span>}
      </div>
      {children}
    </div>
  );
}
