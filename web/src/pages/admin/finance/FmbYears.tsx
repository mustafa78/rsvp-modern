import { useEffect, useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { api } from '../../../api/client';
import { EditIcon, iconAction } from '../../../components/ActionIcons';
import { FinanceYear, FundCode, money, useFund } from '../../../lib/finance';
import { errMsg } from '../../../lib/webinars';
import FinanceShell from './FinanceShell';
import ExpenseShell from './expenses/ExpenseShell';
import { Notice, StatusPill, YEAR_TONE, btn, card, dateText, field, label, table, yearStatusText } from './ui';

type Form = { id: number | null; label: string; startsOn: string; endsOn: string; firstUnitRate: string; multiUnitRate: string };
const EMPTY: Form = { id: null, label: '', startsOn: '', endsOn: '', firstUnitRate: '786', multiUnitRate: '553' };

/**
 * Super Admin only: create a fund's years, open and close them. A fund with income (FMB) also
 * carries the two takhmeen rates; a fund without (Niyaz) hides them and sends 0 for both.
 */
export default function FmbYears({ code = 'FMB' }: { code?: FundCode }) {
  const fmb = useFund(code);
  // Until the department has loaded, assume the rates belong (FMB's screen looks as it always has).
  const rates = fmb.department ? fmb.department.hasIncome : code === 'FMB';
  const short = code === 'FMB' ? 'FMB' : 'Niyaz';
  const qc = useQueryClient();
  const [form, setForm] = useState<Form>(EMPTY);
  const [error, setError] = useState<string | null>(null);
  const [closing, setClosing] = useState<FinanceYear | null>(null);
  // A refusal to close shows inside the dialog, not on the page under it.
  const [closeError, setCloseError] = useState<string | null>(null);
  const openClosing = (y: FinanceYear | null) => { setCloseError(null); setClosing(y); };

  const refresh = () => qc.invalidateQueries({ queryKey: ['finance-years', code] });
  const fail = (e: unknown) => setError(errMsg(e));

  const save = useMutation({
    mutationFn: async () => {
      const body = {
        label: form.label.trim(), startsOn: form.startsOn, endsOn: form.endsOn,
        firstUnitRate: rates ? Number(form.firstUnitRate) : 0, multiUnitRate: rates ? Number(form.multiUnitRate) : 0,
      };
      return form.id ? api.put(`/finance/${code}/years/${form.id}`, body) : api.post(`/finance/${code}/years`, body);
    },
    onSuccess: () => { setForm(EMPTY); setError(null); refresh(); },
    onError: fail,
  });
  const setStatus = useMutation({
    mutationFn: async (v: { id: number; action: 'open' | 'close' }) => api.post(`/finance/${code}/years/${v.id}/${v.action}`, {}),
    onSuccess: () => { setError(null); openClosing(null); refresh(); },
    onError: (e, v) => { if (v.action === 'close') setCloseError(errMsg(e)); else fail(e); },
  });

  const valid = form.label.trim() !== '' && form.startsOn !== '' && form.endsOn !== '' && form.endsOn > form.startsOn
    && (!rates || (form.firstUnitRate !== '' && form.multiUnitRate !== '' && Number(form.firstUnitRate) >= 0 && Number(form.multiUnitRate) >= 0));
  const set = (k: keyof Form) => (e: React.ChangeEvent<HTMLInputElement>) => setForm({ ...form, [k]: e.target.value });

  const body = (
    <>
      {!fmb.department?.canManage ? (
        <Notice>Only the Super Admin can set up years.</Notice>
      ) : (
        <div className="space-y-5">
          {error && <Notice tone="error">{error}</Notice>}

          <RecordsMailbox code={code} short={short} current={fmb.department?.recordsEmail ?? null} emailOn={!!fmb.department?.emailOn} />

          <div className={table.wrap}>
            <div className="relative overflow-x-auto">
              <table className="min-w-full text-sm">
                <thead className={table.head}>
                  <tr>
                    <th className={table.th}>Year</th>
                    <th className={table.th}>Runs</th>
                    {rates && <th className={`${table.th} text-right`}>1 unit</th>}
                    {rates && <th className={`${table.th} text-right`}>Each, 2 or more</th>}
                    <th className={table.th}>Status</th>
                    <th className={`${table.th} text-right`}>Actions</th>
                  </tr>
                </thead>
                <tbody className={table.body}>
                  {fmb.years.length === 0 && (
                    <tr><td colSpan={rates ? 6 : 4} className={table.empty}>
                      <div className="font-medium text-gray-900">No years yet</div>
                      <div className="mt-1">Create the first one below.</div>
                    </td></tr>
                  )}
                  {fmb.years.map((y) => (
                    <tr key={y.id} className={`${table.row} ${form.id === y.id ? 'bg-purple-50/60' : ''}`}>
                      <td className={`${table.td} font-semibold text-gray-900`}>{y.label}</td>
                      <td className={`${table.td} whitespace-nowrap text-gray-600`}>
                        {dateText(y.startsOn)} <span className="text-gray-300" aria-hidden="true">→</span><span className="sr-only">to</span> {dateText(y.endsOn)}
                      </td>
                      {rates && <td className={`${table.td} text-right tabular-nums text-gray-900`}>{money(y.firstUnitRate)}</td>}
                      {rates && <td className={`${table.td} text-right tabular-nums text-gray-900`}>{money(y.multiUnitRate)}</td>}
                      <td className={table.td}><StatusPill tone={YEAR_TONE[y.status]}>{yearStatusText(y.status)}</StatusPill></td>
                      <td className="px-4 py-2">
                        <div className="flex items-center justify-end gap-2">
                          <button type="button" className={iconAction('purple')} title={`Edit ${y.label}`} aria-label={`Edit ${y.label}`}
                            onClick={() => setForm({ id: y.id, label: y.label, startsOn: y.startsOn, endsOn: y.endsOn, firstUnitRate: String(y.firstUnitRate), multiUnitRate: String(y.multiUnitRate) })}>
                            <EditIcon />
                          </button>
                          {y.status !== 'OPEN' && (
                            <button type="button" className={`${btn.secondary} px-3 py-1.5 text-emerald-700`}
                              onClick={() => setStatus.mutate({ id: y.id, action: 'open' })} disabled={setStatus.isPending}>
                              {y.status === 'CLOSED' ? 'Reopen' : 'Open'}
                            </button>
                          )}
                          {y.status === 'OPEN' && (
                            <button type="button" className={`${btn.secondary} px-3 py-1.5`} onClick={() => openClosing(y)}>Close</button>
                          )}
                        </div>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>

          <form className={`${card} overflow-hidden`} onSubmit={(e) => { e.preventDefault(); if (valid) save.mutate(); }}>
            <div className="border-b border-gray-100 px-5 py-4 sm:px-6">
              <h2 className="font-semibold text-gray-900">{form.id ? `Edit ${form.label || 'year'}` : 'New year'}</h2>
              <p className="mt-0.5 text-sm text-gray-500">
                {rates
                  ? 'A new year starts as a draft. Janab can record takhmeen only after you open it.'
                  : `A new year starts as a draft. ${short} receipts can be approved only into an open year.`}
              </p>
            </div>
            <div className={`grid grid-cols-1 gap-4 px-5 py-5 sm:grid-cols-2 sm:px-6 ${rates ? 'lg:grid-cols-5' : 'lg:grid-cols-3'}`}>
              <div>
                <label className={label} htmlFor="year-label">Name</label>
                <input id="year-label" className={`${field} mt-1.5`} value={form.label} onChange={set('label')} placeholder={code === 'FMB' ? '1448-49H' : '1448H'} maxLength={30} />
              </div>
              <div>
                <label className={label} htmlFor="year-starts">Starts <span className="font-normal text-gray-400">({code === 'FMB' ? '1 Shawwal' : '1 Moharram'})</span></label>
                <input id="year-starts" type="date" className={`${field} mt-1.5`} value={form.startsOn} onChange={set('startsOn')} />
              </div>
              <div>
                <label className={label} htmlFor="year-ends">Ends <span className="font-normal text-gray-400">({code === 'FMB' ? 'end of Ramadan' : 'end of Zilhaj'})</span></label>
                <input id="year-ends" type="date" className={`${field} mt-1.5`} value={form.endsOn} onChange={set('endsOn')} />
              </div>
              {rates && <div>
                <label className={label} htmlFor="year-first">1 unit</label>
                <div className="relative mt-1.5">
                  <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-gray-400">$</span>
                  <input id="year-first" className={`${field} pl-7 tabular-nums`} inputMode="decimal" value={form.firstUnitRate} onChange={set('firstUnitRate')} />
                </div>
              </div>}
              {rates && <div>
                <label className={label} htmlFor="year-multi">Each, 2 or more</label>
                <div className="relative mt-1.5">
                  <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-gray-400">$</span>
                  <input id="year-multi" className={`${field} pl-7 tabular-nums`} inputMode="decimal" value={form.multiUnitRate} onChange={set('multiUnitRate')} />
                </div>
              </div>}
            </div>
            <div className="flex flex-wrap items-center justify-between gap-3 border-t border-gray-100 bg-gray-50/70 px-5 py-4 sm:px-6">
              <p className="text-xs text-gray-500">
                {rates ? 'Changing the rates does not change takhmeen already recorded.' : 'Each expense counts in the open year that covers its date.'}
              </p>
              <div className="flex gap-2">
                {form.id && <button type="button" onClick={() => setForm(EMPTY)} className={btn.secondary}>Cancel</button>}
                <button type="submit" disabled={!valid || save.isPending} className={btn.primary}>
                  {form.id ? 'Save changes' : 'Create year'}
                </button>
              </div>
            </div>
          </form>
        </div>
      )}

      {closing && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-gray-900/50 p-4 backdrop-blur-sm" role="dialog" aria-modal="true" aria-labelledby="close-year-title">
          <div className="w-full max-w-md rounded-2xl bg-white p-6 shadow-xl">
            <h2 id="close-year-title" className="text-lg font-semibold text-gray-900">Close {closing.label}</h2>
            <p className="mt-2 text-sm text-gray-600">
              {rates
                ? 'Nobody will be able to change takhmeen for this year while it is closed. You can reopen it later.'
                : 'No receipt can be approved or paid into this year while it is closed. You can reopen it later.'}
            </p>
            {closeError && <div className="mt-3" role="alert"><Notice tone="error">{closeError}</Notice></div>}
            <div className="mt-6 flex justify-end gap-2">
              <button type="button" onClick={() => openClosing(null)} className={btn.secondary}>Cancel</button>
              <button type="button" onClick={() => setStatus.mutate({ id: closing.id, action: 'close' })} disabled={setStatus.isPending} className={btn.primary}>Close year</button>
            </div>
          </div>
        </div>
      )}
    </>
  );

  return code === 'FMB' ? (
    <FinanceShell fmb={fmb} title="FMB years" subtitle="Each year runs from 1 Shawwal to the end of Ramadan and carries its own two rates." needsYear={false}>
      {body}
    </FinanceShell>
  ) : (
    <ExpenseShell fund={fmb} title={`${short} years`} subtitle="Each year runs from 1 Moharram to the end of Zilhaj.">
      {body}
    </ExpenseShell>
  );
}

/** Where a copy of every payment record of the fund is emailed: the treasurers' own archive. */
function RecordsMailbox({ code, short, current, emailOn }: { code: string; short: string; current: string | null; emailOn: boolean }) {
  const qc = useQueryClient();
  const [value, setValue] = useState(current ?? '');
  const [saved, setSaved] = useState(false);
  useEffect(() => setValue(current ?? ''), [current]);
  const save = useMutation({
    mutationFn: async () => api.put(`/finance/${code}/records-email`, { email: value.trim() || null }),
    onSuccess: () => { setSaved(true); qc.invalidateQueries({ queryKey: ['finance-departments'] }); },
  });
  const changed = value.trim() !== (current ?? '');
  return (
    <form className={`${card} px-5 py-4 sm:px-6`} onSubmit={(e) => { e.preventDefault(); if (changed) save.mutate(); }}>
      <h2 className="font-semibold text-gray-900">Payment records mailbox</h2>
      <p className="mt-0.5 text-sm text-gray-500">
        When a {short} payment is recorded, its record and receipts are emailed to the person paid, and a copy is sent here
        for the treasurer's files. Leave it empty to send no copy.
      </p>
      <div className="mt-3 flex flex-wrap items-end gap-3">
        <div className="min-w-0 flex-1 basis-64">
          <label className={label} htmlFor="records-email">Email address</label>
          <input id="records-email" type="email" className={`${field} mt-1.5`} value={value} maxLength={255} autoComplete="off"
            placeholder="treasurer@example.com" onChange={(e) => { setValue(e.target.value); setSaved(false); }} />
        </div>
        <button type="submit" className={`${btn.primary} min-h-[44px]`} disabled={!changed || save.isPending}>
          {save.isPending ? 'Saving…' : 'Save'}
        </button>
      </div>
      {save.error ? <p className="mt-2 text-sm text-red-700" role="alert">{errMsg(save.error)}</p> : null}
      {saved && !changed && <p className="mt-2 text-sm text-emerald-700" role="status">Saved.</p>}
      {!emailOn && (
        <p className="mt-2 text-sm text-amber-700">
          Email is off on this site, so nothing is sent yet. Treasurers can download each payment record from To pay.
        </p>
      )}
    </form>
  );
}
