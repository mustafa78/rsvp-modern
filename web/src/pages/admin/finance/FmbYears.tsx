import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { api } from '../../../api/client';
import { EditIcon, iconAction } from '../../../components/ActionIcons';
import { FinanceYear, money, useFmb } from '../../../lib/finance';
import { errMsg } from '../../../lib/webinars';
import FinanceShell from './FinanceShell';
import { Notice, StatusPill, YEAR_TONE, btn, card, dateText, field, label, table, yearStatusText } from './ui';

type Form = { id: number | null; label: string; startsOn: string; endsOn: string; firstUnitRate: string; multiUnitRate: string };
const EMPTY: Form = { id: null, label: '', startsOn: '', endsOn: '', firstUnitRate: '786', multiUnitRate: '553' };

/** Super Admin only: create FMB years, set the two rates, open and close them. */
export default function FmbYears() {
  const fmb = useFmb();
  const qc = useQueryClient();
  const [form, setForm] = useState<Form>(EMPTY);
  const [error, setError] = useState<string | null>(null);
  const [closing, setClosing] = useState<FinanceYear | null>(null);

  const refresh = () => qc.invalidateQueries({ queryKey: ['finance-years', 'FMB'] });
  const fail = (e: unknown) => setError(errMsg(e));

  const save = useMutation({
    mutationFn: async () => {
      const body = {
        label: form.label.trim(), startsOn: form.startsOn, endsOn: form.endsOn,
        firstUnitRate: Number(form.firstUnitRate), multiUnitRate: Number(form.multiUnitRate),
      };
      return form.id ? api.put(`/finance/FMB/years/${form.id}`, body) : api.post('/finance/FMB/years', body);
    },
    onSuccess: () => { setForm(EMPTY); setError(null); refresh(); },
    onError: fail,
  });
  const setStatus = useMutation({
    mutationFn: async (v: { id: number; action: 'open' | 'close' }) => api.post(`/finance/FMB/years/${v.id}/${v.action}`, {}),
    onSuccess: () => { setError(null); setClosing(null); refresh(); },
    onError: fail,
  });

  const valid = form.label.trim() !== '' && form.startsOn !== '' && form.endsOn !== '' && form.endsOn > form.startsOn
    && form.firstUnitRate !== '' && form.multiUnitRate !== '' && Number(form.firstUnitRate) >= 0 && Number(form.multiUnitRate) >= 0;
  const set = (k: keyof Form) => (e: React.ChangeEvent<HTMLInputElement>) => setForm({ ...form, [k]: e.target.value });

  return (
    <FinanceShell fmb={fmb} title="FMB years" subtitle="Each year runs from 1 Shawwal to the end of Ramadan and carries its own two rates." needsYear={false}>
      {!fmb.department?.canManage ? (
        <Notice>Only the Super Admin can set up years.</Notice>
      ) : (
        <div className="space-y-5">
          {error && <Notice tone="error">{error}</Notice>}

          <div className={table.wrap}>
            <div className="overflow-x-auto">
              <table className="min-w-full text-sm">
                <thead className={table.head}>
                  <tr>
                    <th className={table.th}>Year</th>
                    <th className={table.th}>Runs</th>
                    <th className={`${table.th} text-right`}>1 unit</th>
                    <th className={`${table.th} text-right`}>Each, 2 or more</th>
                    <th className={table.th}>Status</th>
                    <th className={`${table.th} text-right`}>Actions</th>
                  </tr>
                </thead>
                <tbody className={table.body}>
                  {fmb.years.length === 0 && (
                    <tr><td colSpan={6} className={table.empty}>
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
                      <td className={`${table.td} text-right tabular-nums text-gray-900`}>{money(y.firstUnitRate)}</td>
                      <td className={`${table.td} text-right tabular-nums text-gray-900`}>{money(y.multiUnitRate)}</td>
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
                            <button type="button" className={`${btn.secondary} px-3 py-1.5`} onClick={() => setClosing(y)}>Close</button>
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
                A new year starts as a draft. Janab can record takhmeen only after you open it.
              </p>
            </div>
            <div className="grid grid-cols-1 gap-4 px-5 py-5 sm:grid-cols-2 sm:px-6 lg:grid-cols-5">
              <div>
                <label className={label} htmlFor="year-label">Name</label>
                <input id="year-label" className={`${field} mt-1.5`} value={form.label} onChange={set('label')} placeholder="1448-49H" maxLength={30} />
              </div>
              <div>
                <label className={label} htmlFor="year-starts">Starts <span className="font-normal text-gray-400">(1 Shawwal)</span></label>
                <input id="year-starts" type="date" className={`${field} mt-1.5`} value={form.startsOn} onChange={set('startsOn')} />
              </div>
              <div>
                <label className={label} htmlFor="year-ends">Ends <span className="font-normal text-gray-400">(end of Ramadan)</span></label>
                <input id="year-ends" type="date" className={`${field} mt-1.5`} value={form.endsOn} onChange={set('endsOn')} />
              </div>
              <div>
                <label className={label} htmlFor="year-first">1 unit</label>
                <div className="relative mt-1.5">
                  <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-gray-400">$</span>
                  <input id="year-first" className={`${field} pl-7 tabular-nums`} inputMode="decimal" value={form.firstUnitRate} onChange={set('firstUnitRate')} />
                </div>
              </div>
              <div>
                <label className={label} htmlFor="year-multi">Each, 2 or more</label>
                <div className="relative mt-1.5">
                  <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-gray-400">$</span>
                  <input id="year-multi" className={`${field} pl-7 tabular-nums`} inputMode="decimal" value={form.multiUnitRate} onChange={set('multiUnitRate')} />
                </div>
              </div>
            </div>
            <div className="flex flex-wrap items-center justify-between gap-3 border-t border-gray-100 bg-gray-50/70 px-5 py-4 sm:px-6">
              <p className="text-xs text-gray-500">Changing the rates does not change takhmeen already recorded.</p>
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
            <p className="mt-2 text-sm text-gray-600">Nobody will be able to change takhmeen for this year while it is closed. You can reopen it later.</p>
            <div className="mt-6 flex justify-end gap-2">
              <button type="button" onClick={() => setClosing(null)} className={btn.secondary}>Cancel</button>
              <button type="button" onClick={() => setStatus.mutate({ id: closing.id, action: 'close' })} disabled={setStatus.isPending} className={btn.primary}>Close year</button>
            </div>
          </div>
        </div>
      )}
    </FinanceShell>
  );
}
