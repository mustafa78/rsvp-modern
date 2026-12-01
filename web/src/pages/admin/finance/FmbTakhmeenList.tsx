import { ReactNode, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import * as XLSX from 'xlsx';
import { api } from '../../../api/client';
import { EditIcon, iconAction } from '../../../components/ActionIcons';
import { FamiliesResponse, money, unitsText, useFmb } from '../../../lib/finance';
import { errMsg } from '../../../lib/webinars';
import FinanceShell from './FinanceShell';
import { Avatar, DownloadIcon, Notice, ProgressBar, SearchIcon, Segmented, StatusPill, btn, card, field, table } from './ui';

type Filter = 'ALL' | 'DONE' | 'NOT_DONE';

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
      (filter === 'ALL' || f.status === filter) &&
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
      Status: f.status === 'DONE' ? 'Done' : 'Not done yet',
      Reason: f.takhmeen?.overrideReason ?? '',
      Note: f.takhmeen?.note ?? '',
    })));
    const book = XLSX.utils.book_new();
    XLSX.utils.book_append_sheet(book, sheet, data.year.label.slice(0, 31));
    XLSX.writeFile(book, `fmb-takhmeen-${data.year.label}.xlsx`);
  };

  const canPledge = fmb.department?.canPledge && fmb.year?.status === 'OPEN';
  const totals = data?.totals;
  const shownTakhmeen = rows.reduce((sum, f) => sum + (f.takhmeen?.amount ?? 0), 0);
  const shownZabihat = rows.reduce((sum, f) => sum + (f.zabihat?.amount ?? 0), 0);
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

        <section className={`${card} grid grid-cols-2 divide-gray-100 lg:grid-cols-4 lg:divide-x`} aria-label="Totals for the year">
          <Stat label="Takhmeen pledged" value={money(totals?.takhmeenTotal)} emphasis />
          <Stat label="Zabihat pledged" value={money(totals?.zabihatTotal)} />
          <Stat label="Families done" value={totals ? `${totals.done}` : '–'} suffix={totals ? `of ${totals.families}` : undefined}>
            {totals && (
              <div className="mt-2 flex items-center gap-2">
                <ProgressBar done={totals.done} total={totals.families} className="flex-1" />
                <span className="text-xs font-medium tabular-nums text-gray-500">{pct}%</span>
              </div>
            )}
          </Stat>
          <Stat label="Still to do" value={totals ? String(totals.families - totals.done) : '–'} suffix={totals ? 'families' : undefined} />
        </section>

        <div className="flex flex-wrap items-center justify-between gap-3">
          <Segmented<Filter> label="Show families" value={filter} onChange={setFilter} options={[
            { value: 'ALL', label: 'All', count: totals?.families },
            { value: 'DONE', label: 'Done', count: totals?.done },
            { value: 'NOT_DONE', label: 'Not done yet', count: totals ? totals.families - totals.done : undefined },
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
          <div className="overflow-x-auto">
            <table className="min-w-full text-sm">
              <thead className={table.head}>
                <tr>
                  <th className={table.th}>Family</th>
                  <th className={`${table.th} text-right`}>{data?.previousYearLabel ?? 'Last year'}</th>
                  <th className={`${table.th} text-right`}>Units</th>
                  <th className={`${table.th} text-right`}>Takhmeen</th>
                  <th className={`${table.th} text-right`}>Zabihat</th>
                  <th className={table.th}>Status</th>
                  {canPledge && <th className={`${table.th} text-right`}><span className="sr-only">Actions</span></th>}
                </tr>
              </thead>
              <tbody className={table.body}>
                {isLoading && <tr><td colSpan={7} className={table.empty}>Loading families…</td></tr>}
                {!isLoading && rows.length === 0 && (
                  <tr><td colSpan={7} className={table.empty}>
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
                          <div className="font-medium text-gray-900">{f.name}</div>
                          <div className="text-xs tabular-nums text-gray-500">
                            ITS {f.itsNumber}{!f.active && <span className="text-amber-700"> · no longer an active head of family</span>}
                          </div>
                        </div>
                      </div>
                    </td>
                    <td className={`${table.td} text-right tabular-nums text-gray-500`}>{f.lastYearTakhmeen ? money(f.lastYearTakhmeen.amount) : '–'}</td>
                    <td className={`${table.td} text-right tabular-nums text-gray-700`}>{f.takhmeen ? unitsText(f.takhmeen.units) : '–'}</td>
                    <td className={`${table.td} text-right tabular-nums`}>
                      <span className={f.takhmeen ? 'font-semibold text-gray-900' : 'text-gray-400'}>{f.takhmeen ? money(f.takhmeen.amount) : '–'}</span>
                      {f.takhmeen?.overrideReason && (
                        <div className="ml-auto max-w-[16rem] truncate text-xs text-gray-500" title={f.takhmeen.overrideReason}>{f.takhmeen.overrideReason}</div>
                      )}
                    </td>
                    <td className={`${table.td} text-right tabular-nums ${f.zabihat ? 'text-gray-700' : 'text-gray-400'}`}>{f.zabihat ? money(f.zabihat.amount) : '–'}</td>
                    <td className={table.td}>
                      {f.status === 'DONE' ? <StatusPill tone="green">Done</StatusPill> : <StatusPill tone="gray">Not done yet</StatusPill>}
                    </td>
                    {canPledge && (
                      <td className="px-4 py-2 text-right">
                        <Link className={iconAction('purple')} to={`/admin/finance/fmb/entry?year=${fmb.year!.id}&family=${f.personId}`}
                          title={f.status === 'DONE' ? `Change takhmeen for ${f.name}` : `Do takhmeen for ${f.name}`}
                          aria-label={f.status === 'DONE' ? `Change takhmeen for ${f.name}` : `Do takhmeen for ${f.name}`}>
                          <EditIcon />
                        </Link>
                      </td>
                    )}
                  </tr>
                ))}
              </tbody>
              {rows.length > 0 && (
                <tfoot className="border-t border-gray-200 bg-gray-50/80 text-sm">
                  <tr>
                    <td className={`${table.td} font-medium text-gray-600`} colSpan={3}>
                      {rows.length === data?.families.length ? `All ${rows.length} families` : `${rows.length} of ${data?.families.length} families shown`}
                    </td>
                    <td className={`${table.td} text-right font-semibold tabular-nums text-gray-900`}>{money(shownTakhmeen)}</td>
                    <td className={`${table.td} text-right font-semibold tabular-nums text-gray-900`}>{money(shownZabihat)}</td>
                    <td className={table.td} colSpan={canPledge ? 2 : 1} />
                  </tr>
                </tfoot>
              )}
            </table>
          </div>
        </div>
        <p className="text-xs text-gray-500">Payments and balances will appear here once collection is added.</p>
      </div>
    </FinanceShell>
  );
}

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
