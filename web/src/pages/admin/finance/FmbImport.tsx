import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import * as XLSX from 'xlsx';
import { api } from '../../../api/client';
import { money, useFmb } from '../../../lib/finance';
import { errMsg } from '../../../lib/webinars';
import FinanceShell from './FinanceShell';
import { CheckIcon, Notice, UploadIcon, btn, card, field, label, table } from './ui';

type Row = { itsNumber: string; name: string; units: number | null; amount: number | null; zabihatAmount: number | null; note: string | null };
type Result = { takhmeenSaved: number; zabihatSaved: number; skippedHandEntered: number; unknownIts: string[] };

const num = (v: unknown): number | null => (typeof v === 'number' && Number.isFinite(v) ? v : null);

/**
 * Reads the family block of a takhmeen sheet. Columns are those of the 1447-48 sheet:
 * A ITS, B name, C Zabihat, E units, F amount.
 *
 * The block starts under the header row that has "ITS" in column A and ends at the subtotal row
 * (no ITS, and an amount equal to the sum of the rows above it) or at a second "ITS" header. The one-off
 * contributions further down the sheet are not read.
 */
function readSheet(sheet: XLSX.WorkSheet): { rows: Row[]; noIts: string[] } {
  const table = XLSX.utils.sheet_to_json<unknown[]>(sheet, { header: 1, raw: true, defval: null });
  const header = table.findIndex((r) => String(r?.[0] ?? '').trim().toUpperCase() === 'ITS');
  const rows: Row[] = [];
  const noIts: string[] = [];
  if (header < 0) return { rows, noIts };
  let running = 0;
  for (const r of table.slice(header + 1)) {
    const first = String(r?.[0] ?? '').trim().replace(/\.0$/, '');
    const name = String(r?.[1] ?? '').trim();
    if (first.toUpperCase() === 'ITS') break;
    const rawAmount = num(r?.[5]);
    // The subtotal row: no ITS, and its amount is the sum of everything above it.
    if (first === '' && rawAmount !== null && running > 0 && Math.abs(rawAmount - running) < 0.01) break;
    if (first === '' && name === '') {
      if (rawAmount !== null) break;
      continue;
    }
    running += rawAmount ?? 0;
    const units = num(r[4]);
    let amount = rawAmount;
    const zabihat = num(r[2]);
    // An empty row for a family means takhmeen has not been done, not a takhmeen of zero.
    if (amount === 0 && units === null) amount = null;
    if (amount === null && (zabihat === null || zabihat === 0)) continue;
    if (!/^\d{8}$/.test(first)) {
      noIts.push(name || first);
      continue;
    }
    rows.push({ itsNumber: first, name, units: units !== null && units <= 99 ? units : null, amount, zabihatAmount: zabihat, note: null });
  }
  return { rows, noIts };
}

/** Super Admin only: bring a year's figures in from the spreadsheet, after checking them on screen. */
export default function FmbImport() {
  const fmb = useFmb();
  const qc = useQueryClient();
  const [book, setBook] = useState<XLSX.WorkBook | null>(null);
  const [sheetName, setSheetName] = useState('');
  const [fileName, setFileName] = useState('');
  const [rows, setRows] = useState<Row[]>([]);
  const [noIts, setNoIts] = useState<string[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<Result | null>(null);

  const choose = (b: XLSX.WorkBook, name: string) => {
    setSheetName(name);
    const read = readSheet(b.Sheets[name]);
    setRows(read.rows);
    setNoIts(read.noIts);
    setResult(null);
  };

  const onFile = async (file: File | undefined) => {
    setError(null);
    setResult(null);
    if (!file) return;
    try {
      const b = XLSX.read(await file.arrayBuffer(), { type: 'array' });
      setBook(b);
      setFileName(file.name);
      choose(b, b.SheetNames[b.SheetNames.length - 1]);
    } catch {
      setError('That file could not be read. Choose the .xlsx takhmeen spreadsheet.');
    }
  };

  const run = useMutation({
    mutationFn: async () =>
      (await api.post(`/finance/FMB/years/${fmb.year!.id}/import`, {
        // Names stay in the browser; the server matches on ITS.
        rows: rows.map(({ itsNumber, units, amount, zabihatAmount, note }) => ({ itsNumber, units, amount, zabihatAmount, note })),
      })).data as Result,
    onSuccess: (r) => { setResult(r); setError(null); qc.invalidateQueries({ queryKey: ['finance-families', fmb.year!.id] }); },
    onError: (e) => setError(errMsg(e)),
  });

  const total = rows.reduce((sum, r) => sum + (r.amount ?? 0), 0);
  const repeated = rows.map((r) => r.itsNumber).filter((its, i, all) => all.indexOf(its) !== i);

  return (
    <FinanceShell fmb={fmb} title="Import from spreadsheet" subtitle="Bring a year's takhmeen in from the Excel sheet, after checking it on screen.">
      {!fmb.department?.canManage ? (
        <Notice>Only the Super Admin can import.</Notice>
      ) : (
        <div className="space-y-5">
          <Notice tone="warn" title="Production only">
            Real family figures belong on the production site. Do not import the real spreadsheet into QA or a test copy.
          </Notice>
          {error && <Notice tone="error">{error}</Notice>}

          <div className={`${card} p-5 sm:p-6`}>
            <div className="flex flex-wrap items-start justify-between gap-4">
              <div className="min-w-0 max-w-2xl">
                <h2 className="font-semibold text-gray-900">Importing into {fmb.year?.label}</h2>
                <ul className="mt-2 space-y-1.5 text-sm text-gray-600">
                  <li className="flex gap-2"><CheckIcon className="mt-0.5 h-4 w-4 flex-shrink-0 text-emerald-600" /> The file is read in your browser. Only ITS numbers, units and amounts are sent.</li>
                  <li className="flex gap-2"><CheckIcon className="mt-0.5 h-4 w-4 flex-shrink-0 text-emerald-600" /> Takhmeen already entered by hand in the app is never overwritten.</li>
                  <li className="flex gap-2"><CheckIcon className="mt-0.5 h-4 w-4 flex-shrink-0 text-emerald-600" /> The import can be run again safely.</li>
                </ul>
              </div>
            </div>
            <div className="mt-5 flex flex-wrap items-end gap-4">
              <div>
                <span className={label}>Spreadsheet</span>
                <label htmlFor="import-file" className={`${btn.secondary} mt-1.5 cursor-pointer focus-within:outline focus-within:outline-2 focus-within:outline-offset-2 focus-within:outline-purple-600`}>
                  <UploadIcon /> {fileName ? 'Choose another file' : 'Choose .xlsx file'}
                  <input id="import-file" type="file" accept=".xlsx,.xls" className="sr-only" onChange={(e) => onFile(e.target.files?.[0])} />
                </label>
              </div>
              {book && (
                <div>
                  <label className={label} htmlFor="import-sheet">Sheet</label>
                  <select id="import-sheet" className={`${field} mt-1.5 w-auto pr-8`} value={sheetName} onChange={(e) => choose(book, e.target.value)}>
                    {book.SheetNames.map((n) => <option key={n} value={n}>{n}</option>)}
                  </select>
                </div>
              )}
              {fileName && <span className="pb-2 text-sm text-gray-500">{fileName}</span>}
            </div>
          </div>

          {book && rows.length === 0 && (
            <Notice title="No family rows were found on this sheet">It needs a header row with "ITS" in the first column.</Notice>
          )}

          {rows.length > 0 && (
            <>
              {noIts.length > 0 && (
                <Notice tone="warn" title={`${noIts.length} ${noIts.length === 1 ? 'row has' : 'rows have'} no ITS number and will not be imported`}>
                  {noIts.join('; ')}. Enter these by hand.
                </Notice>
              )}
              {repeated.length > 0 && (
                <Notice tone="warn" title="Some ITS numbers appear more than once">
                  The last row for each will be used: {[...new Set(repeated)].join(', ')}.
                </Notice>
              )}
              {result && (
                <Notice tone="success" title={`Imported ${result.takhmeenSaved} takhmeen and ${result.zabihatSaved} Zabihat amounts`}>
                  {result.skippedHandEntered > 0 && `Left ${result.skippedHandEntered} alone because they were entered by hand. `}
                  {result.unknownIts.length > 0 && `No user in the app for ITS: ${result.unknownIts.join(', ')}.`}
                </Notice>
              )}

              <div className={table.wrap}>
                <div className="flex flex-wrap items-center justify-between gap-3 border-b border-gray-100 px-5 py-4">
                  <div>
                    <div className="font-semibold text-gray-900">
                      <span className="tabular-nums">{rows.length}</span> families <span className="mx-1 text-gray-300" aria-hidden="true">·</span> takhmeen total <span className="tabular-nums">{money(total)}</span>
                    </div>
                    <div className="mt-0.5 text-sm text-gray-500">Check a few rows against the sheet before importing.</div>
                  </div>
                  <button type="button" onClick={() => run.mutate()} disabled={run.isPending || fmb.year?.status === 'CLOSED'} className={btn.primary}>
                    {run.isPending ? 'Importing…' : `Import ${rows.length} families`}
                  </button>
                </div>
                <div className="max-h-[28rem] overflow-auto">
                  <table className="min-w-full text-sm">
                    <thead className={`${table.head} sticky top-0 bg-gray-50`}>
                      <tr>
                        <th className={table.th}>ITS</th><th className={table.th}>Name in sheet</th>
                        <th className={`${table.th} text-right`}>Units</th><th className={`${table.th} text-right`}>Takhmeen</th><th className={`${table.th} text-right`}>Zabihat</th>
                      </tr>
                    </thead>
                    <tbody className={table.body}>
                      {rows.map((r) => (
                        <tr key={`${r.itsNumber}-${r.name}-${r.amount}`} className={table.row}>
                          <td className="px-4 py-2.5 tabular-nums text-gray-500">{r.itsNumber}</td>
                          <td className="px-4 py-2.5 font-medium text-gray-900">{r.name}</td>
                          <td className="px-4 py-2.5 text-right tabular-nums text-gray-700">{r.units ?? '–'}</td>
                          <td className="px-4 py-2.5 text-right font-medium tabular-nums text-gray-900">{money(r.amount)}</td>
                          <td className="px-4 py-2.5 text-right tabular-nums text-gray-700">{money(r.zabihatAmount)}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </div>
            </>
          )}
        </div>
      )}
    </FinanceShell>
  );
}
