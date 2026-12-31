import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import * as XLSX from 'xlsx';
import { api } from '../../../../api/client';
import { useFund } from '../../../../lib/finance';
import { ExpenseCategory, ExpenseRow, LINE_TEXT, LINE_TONE, LineStatus, dollars } from '../../../../lib/expenses';
import { errMsg } from '../../../../lib/webinars';
import { DownloadIcon, Notice, SearchIcon, StatusPill, btn, dateText, field, label, table } from '../ui';
import { FundReceiptView } from '../../../expenses/ReceiptView';
import ExpenseShell, { FinanceLocked, fundShortName, useRouteFund } from './ExpenseShell';

type Fund = ReturnType<typeof useFund>;

const STATUSES = Object.keys(LINE_TEXT) as LineStatus[];
const ALL = 'all';

/** Every expense line of the fund, with a search, filters and an Excel export. */
export default function ExpenseList() {
  const code = useRouteFund();
  const fund = useFund(code ?? 'FMB');
  if (!code) return <FinanceLocked title="Finance" message="Page not found." />;
  return (
    <ExpenseShell fund={fund} title="All expenses" subtitle="Every expense of the fund, whoever paid it.">
      <ListBody fund={fund} />
    </ExpenseShell>
  );
}

function ListBody({ fund }: { fund: Fund }) {
  const code = fund.code;
  const d = fund.department;
  const short = fundShortName(code);
  const [allYears, setAllYears] = useState(false);
  const [status, setStatus] = useState<LineStatus | ''>('');
  const [categoryId, setCategoryId] = useState<number | null>(null);
  const [search, setSearch] = useState('');
  const [q, setQ] = useState('');
  const [viewing, setViewing] = useState<number | null>(null);

  // The search goes to the server once typing pauses.
  useEffect(() => {
    const t = window.setTimeout(() => setQ(search.trim()), 300);
    return () => window.clearTimeout(t);
  }, [search]);

  const yearId = allYears ? null : fund.year?.id ?? null;
  const yearLabel = allYears ? 'All years' : fund.year?.label ?? 'All years';
  const params = new URLSearchParams();
  if (yearId) params.set('yearId', String(yearId));
  if (status) params.set('status', status);
  if (categoryId) params.set('categoryId', String(categoryId));
  if (q) params.set('q', q);
  const qs = params.toString();

  const rows = useQuery<ExpenseRow[]>({
    queryKey: ['finance-expenses', code, yearId, status, categoryId, q],
    queryFn: async () => (await api.get(`/finance/${code}/expenses${qs ? `?${qs}` : ''}`)).data,
    enabled: !!d,
    retry: false,
  });
  const categories = useQuery<ExpenseCategory[]>({
    queryKey: ['finance-expense-categories', code],
    queryFn: async () => (await api.get(`/finance/${code}/expense-categories`)).data,
    enabled: !!d,
    retry: false,
    staleTime: 60_000,
  });

  const list = rows.data ?? [];
  // What was not approved is listed, but it is not an expense, so it is left out of the total.
  const counted = list.filter((r) => r.status !== 'DECLINED');
  const shownCents = counted.reduce((s, r) => s + Math.round(r.amount * 100), 0);
  const forText = (r: ExpenseRow) => r.eventLabel ?? `${short}, general`;
  const shopperText = (r: ExpenseRow) => (r.fundPaid ? '' : r.shopperName ?? '');

  const exportExcel = () => {
    const sheet = XLSX.utils.json_to_sheet(list.map((r) => ({
      Date: r.expenseDate,
      Shopper: shopperText(r),
      Store: r.storeName ?? '',
      For: forText(r),
      Category: r.categoryName ?? '',
      Description: r.description ?? '',
      Amount: r.amount,
      Status: LINE_TEXT[r.status],
      Contribution: r.noRepayment ? 'Yes' : '',
      'Paid from the fund': r.fundPaid ? 'Yes' : '',
      Year: r.yearLabel ?? '',
      'Paid on': r.paidOn ?? '',
    })));
    const book = XLSX.utils.book_new();
    XLSX.utils.book_append_sheet(book, sheet, `${short} expenses`.slice(0, 31));
    XLSX.writeFile(book, `${short.toLowerCase()}-expenses-${yearLabel.replace(/[^\w.-]+/g, '-')}.xlsx`);
  };

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-end gap-3">
        <div className="min-w-0 flex-1 basis-56">
          <label htmlFor="ex-search" className={label}>Search</label>
          <div className="relative mt-1">
            <SearchIcon className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-gray-400" />
            <input id="ex-search" type="search" className={`${field} pl-9`} placeholder="Shopper, store or description"
              value={search} onChange={(e) => setSearch(e.target.value)} />
          </div>
        </div>
        <div className="min-w-0 basis-36">
          <label htmlFor="ex-year" className={label}>Year</label>
          <select id="ex-year" className={`${field} mt-1`} value={allYears || !fund.year ? ALL : fund.year.id}
            onChange={(e) => {
              if (e.target.value === ALL) { setAllYears(true); return; }
              setAllYears(false);
              fund.setYear(Number(e.target.value));
            }}>
            <option value={ALL}>All years</option>
            {fund.years.map((y) => <option key={y.id} value={y.id}>{y.label}</option>)}
          </select>
        </div>
        <div className="min-w-0 basis-40">
          <label htmlFor="ex-status" className={label}>Status</label>
          <select id="ex-status" className={`${field} mt-1`} value={status} onChange={(e) => setStatus(e.target.value as LineStatus | '')}>
            <option value="">Every status</option>
            {STATUSES.map((s) => <option key={s} value={s}>{LINE_TEXT[s]}</option>)}
          </select>
        </div>
        <div className="min-w-0 basis-40">
          <label htmlFor="ex-category" className={label}>Category</label>
          <select id="ex-category" className={`${field} mt-1`} value={categoryId ?? ''}
            onChange={(e) => setCategoryId(e.target.value === '' ? null : Number(e.target.value))}>
            <option value="">Every category</option>
            {(categories.data ?? []).map((c) => <option key={c.id} value={c.id}>{c.name}{c.active ? '' : ' (retired)'}</option>)}
          </select>
        </div>
        <button type="button" className={`${btn.secondary} min-h-[44px]`} onClick={exportExcel} disabled={list.length === 0}>
          <DownloadIcon /> Export to Excel
        </button>
      </div>

      {rows.error ? <Notice tone="error">{errMsg(rows.error)}</Notice> : (
        <div className={table.wrap}>
          <div className="relative overflow-x-auto">
            <table className="min-w-full text-sm">
              <thead className={table.head}>
                <tr>
                  <th className={table.th}>Date</th>
                  <th className={table.th}>Shopper</th>
                  <th className={table.th}>Store</th>
                  <th className={table.th}>For</th>
                  <th className={table.th}>Category</th>
                  <th className={`${table.th} text-right`}>Amount</th>
                  <th className={table.th}>Status</th>
                </tr>
              </thead>
              <tbody className={table.body}>
                {rows.isLoading && (
                  <tr><td colSpan={7} className={table.empty}><span aria-busy="true">Loading…</span></td></tr>
                )}
                {!rows.isLoading && list.length === 0 && (
                  <tr><td colSpan={7} className={table.empty}>
                    {yearId ? `No expenses match in ${yearLabel}.` : 'No expenses match.'}
                    {yearId && (
                      <button type="button" className={`${btn.quiet} ml-2 min-h-[44px]`} onClick={() => setAllYears(true)}>
                        Look in all years
                      </button>
                    )}
                  </td></tr>
                )}
                {list.map((r) => (
                  <tr key={r.lineId} className={`${table.row} cursor-pointer`} onClick={() => setViewing(r.receiptId)}>
                    <td className={`${table.td} whitespace-nowrap tabular-nums`}>{dateText(r.expenseDate)}</td>
                    <td className={table.td}>
                      <div className="font-medium text-gray-900">{shopperText(r)}</div>
                      {r.noRepayment && <Tag>Contribution</Tag>}
                      {r.fundPaid && <Tag>Paid from the fund</Tag>}
                    </td>
                    <td className={table.td}>
                      <button type="button" onClick={(e) => { e.stopPropagation(); setViewing(r.receiptId); }}
                        className="rounded text-left font-medium text-purple-700 hover:text-purple-900 hover:underline focus-visible:outline focus-visible:outline-2 focus-visible:outline-purple-600">
                        {r.storeName ?? 'Receipt'}<span className="sr-only">: view the whole receipt</span>
                      </button>
                    </td>
                    <td className={table.td}>{forText(r)}</td>
                    <td className={table.td}>
                      {r.categoryName ?? ''}
                      {r.description && <div className="text-xs text-gray-500">{r.description}</div>}
                    </td>
                    <td className={`${table.td} text-right font-medium tabular-nums text-gray-900`}>{dollars(r.amount)}</td>
                    <td className={table.td}>
                      <StatusPill tone={LINE_TONE[r.status]}>{LINE_TEXT[r.status]}</StatusPill>
                      {r.paidOn && <div className="mt-0.5 whitespace-nowrap text-xs text-gray-500">{dateText(r.paidOn)}</div>}
                    </td>
                  </tr>
                ))}
              </tbody>
              {list.length > 0 && (
                <tfoot className="border-t border-gray-200 bg-gray-50/80 text-sm">
                  <tr>
                    <td colSpan={5} className={`${table.td} font-medium text-gray-700`}>
                      {counted.length} {counted.length === 1 ? 'expense' : 'expenses'}
                      {counted.length < list.length && `, not counting ${list.length - counted.length} not approved`}
                    </td>
                    <td className={`${table.td} text-right font-semibold tabular-nums text-gray-900`}>{dollars(shownCents / 100)}</td>
                    <td />
                  </tr>
                </tfoot>
              )}
            </table>
          </div>
        </div>
      )}
      {viewing !== null && <FundReceiptView code={code} receiptId={viewing} onClose={() => setViewing(null)} />}
    </div>
  );
}

function Tag({ children }: { children: string }) {
  return (
    <span className="mt-1 inline-block whitespace-nowrap rounded-full bg-purple-50 px-2 py-0.5 text-[11px] font-medium text-purple-800 ring-1 ring-inset ring-purple-200">
      {children}
    </span>
  );
}
