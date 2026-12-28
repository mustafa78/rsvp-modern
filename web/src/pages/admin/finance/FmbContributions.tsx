import { Fragment, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '../../../api/client';
import { EditIcon, TrashIcon, iconAction } from '../../../components/ActionIcons';
import { Contribution, ContributionType, FamiliesResponse, FamilyRow, STATUS_TEXT, STATUS_TONE, money, todayIso, useFmb } from '../../../lib/finance';
import { errMsg } from '../../../lib/webinars';
import FinanceShell from './FinanceShell';
import { PaymentForm, PaymentHistory } from './payments';
import { Notice, SearchIcon, Segmented, StatusPill, btn, card, dateText, field, label, table } from './ui';

type Giver = 'FAMILY' | 'NAME';
type Form = { id: number | null; typeId: string; giver: Giver; personId: number | null; payerName: string; forDate: string; amount: string; note: string };
const EMPTY: Form = { id: null, typeId: '', giver: 'FAMILY', personId: null, payerName: '', forDate: todayIso(), amount: '', note: '' };

/**
 * One-off contributions that are not takhmeen: sponsoring a Fateha thaali for a day, and FMB hoob.
 * Each is recorded with its amount, then paid off like a takhmeen.
 */
export default function FmbContributions() {
  const fmb = useFmb();
  const qc = useQueryClient();
  const yearId = fmb.year?.id;
  const [form, setForm] = useState<Form>(EMPTY);
  const [showForm, setShowForm] = useState(false);
  const [openRow, setOpenRow] = useState<number | null>(null);
  const [removing, setRemoving] = useState<number | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [saved, setSaved] = useState<string | null>(null);

  const types = useQuery<ContributionType[]>({
    queryKey: ['finance-contribution-types'],
    queryFn: async () => (await api.get('/finance/FMB/contribution-types')).data,
    enabled: !!fmb.department,
  });
  const list = useQuery<Contribution[]>({
    queryKey: ['finance-contributions', yearId],
    queryFn: async () => (await api.get(`/finance/FMB/years/${yearId}/contributions`)).data,
    enabled: !!yearId,
  });
  const families = useQuery<FamiliesResponse>({
    queryKey: ['finance-families', yearId],
    queryFn: async () => (await api.get(`/finance/FMB/years/${yearId}/families`)).data,
    enabled: !!yearId,
  });

  const refresh = () => {
    qc.invalidateQueries({ queryKey: ['finance-contributions', yearId] });
    qc.invalidateQueries({ queryKey: ['finance-summary', yearId] });
    qc.invalidateQueries({ queryKey: ['finance-account', yearId] });
  };

  const open = fmb.year?.status === 'OPEN';
  const canCollect = !!fmb.department?.canCollect && open;
  const rows = list.data ?? [];
  const totals = rows.reduce((t, c) => ({ pledged: t.pledged + c.amount, paid: t.paid + c.paid, due: t.due + Math.max(0, c.balance) }),
    { pledged: 0, paid: 0, due: 0 });

  const valid = form.typeId !== '' && form.forDate !== '' && form.amount.trim() !== '' && Number(form.amount) >= 0
    && (form.giver === 'FAMILY' ? form.personId !== null : form.payerName.trim() !== '');

  const save = useMutation({
    mutationFn: async () => {
      const body = {
        typeId: Number(form.typeId), forDate: form.forDate, amount: Number(form.amount), note: form.note,
        personId: form.giver === 'FAMILY' ? form.personId : null,
        payerName: form.giver === 'NAME' ? form.payerName.trim() : null,
      };
      return form.id ? api.put(`/finance/FMB/contributions/${form.id}`, body) : api.post(`/finance/FMB/years/${yearId}/contributions`, body);
    },
    onSuccess: () => { setSaved(form.id ? 'Changes saved.' : 'Entry added.'); setForm(EMPTY); setShowForm(false); setError(null); refresh(); },
    onError: (e) => { setError(errMsg(e)); setSaved(null); },
  });
  const remove = useMutation({
    mutationFn: async (id: number) => api.delete(`/finance/FMB/contributions/${id}`),
    onSuccess: () => { setRemoving(null); setSaved('Entry removed.'); setError(null); refresh(); },
    onError: (e) => { setRemoving(null); setError(errMsg(e)); setSaved(null); },
  });

  const edit = (c: Contribution) => {
    setForm({ id: c.id, typeId: String(c.typeId), giver: c.personId ? 'FAMILY' : 'NAME', personId: c.personId, payerName: c.personId ? '' : c.name,
      forDate: c.forDate, amount: String(c.amount), note: c.note ?? '' });
    setShowForm(true);
    setError(null);
    setSaved(null);
  };
  const pickType = (id: string) => {
    const t = types.data?.find((x) => String(x.id) === id);
    setForm({ ...form, typeId: id, amount: t ? String(t.suggestedAmount) : form.amount });
  };
  const chosen = families.data?.families.find((f) => f.personId === form.personId) ?? null;
  const columns = canCollect ? 8 : 7;

  return (
    <FinanceShell fmb={fmb} title="Fateha thaali and hoob" subtitle="Sponsoring a thaali day, and FMB hoob for fruits or mithai. These are separate from takhmeen.">
      <div className="space-y-5">
        {error && <Notice tone="error">{error}</Notice>}
        {saved && <Notice tone="success">{saved}</Notice>}
        {fmb.year && !open && <Notice tone="warn">This year is not open, so entries and payments cannot be changed.</Notice>}

        <section className={`${card} grid grid-cols-3 divide-x divide-gray-100`} aria-label="Totals">
          <Tile label="Committed" value={money(totals.pledged)} />
          <Tile label="Received" value={money(totals.paid)} />
          <Tile label="Still due" value={money(totals.due)} />
        </section>

        {canCollect && !showForm && (
          <div className="flex justify-end">
            <button type="button" className={btn.primary} onClick={() => { setForm(EMPTY); setShowForm(true); setSaved(null); }}>Add an entry</button>
          </div>
        )}

        {canCollect && showForm && (
          <form className={`${card} overflow-hidden`} onSubmit={(e) => { e.preventDefault(); if (valid) save.mutate(); }}>
            <div className="border-b border-gray-100 px-5 py-4 sm:px-6">
              <h2 className="font-semibold text-gray-900">{form.id ? 'Change entry' : 'New entry'}</h2>
            </div>
            <div className="grid grid-cols-1 gap-4 px-5 py-5 sm:grid-cols-2 sm:px-6 lg:grid-cols-4">
              <div className="sm:col-span-2">
                <label className={label} htmlFor="c-type">What it is for</label>
                <select id="c-type" className={`${field} mt-1.5`} value={form.typeId} onChange={(e) => pickType(e.target.value)}>
                  <option value="">Choose…</option>
                  {(types.data ?? []).map((t) => <option key={t.id} value={t.id}>{t.name} ({money(t.suggestedAmount)})</option>)}
                </select>
              </div>
              <div>
                <label className={label} htmlFor="c-date">Thaali day or occasion</label>
                <input id="c-date" type="date" className={`${field} mt-1.5`} value={form.forDate} onChange={(e) => setForm({ ...form, forDate: e.target.value })} />
              </div>
              <div>
                <label className={label} htmlFor="c-amount">Amount</label>
                <div className="relative mt-1.5">
                  <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-gray-400">$</span>
                  <input id="c-amount" className={`${field} pl-7 font-semibold tabular-nums`} inputMode="decimal" value={form.amount}
                    onChange={(e) => setForm({ ...form, amount: e.target.value.replace(/[^0-9.]/g, '') })} />
                </div>
              </div>
              <div className="sm:col-span-2">
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <span className={label}>From</span>
                  <Segmented<Giver> label="Who it is from" value={form.giver} onChange={(giver) => setForm({ ...form, giver })}
                    options={[{ value: 'FAMILY', label: 'A family in the app' }, { value: 'NAME', label: 'Someone else' }]} />
                </div>
                <div className="mt-1.5">
                  {form.giver === 'FAMILY'
                    ? <FamilyPicker families={families.data?.families ?? []} chosen={chosen} onPick={(personId) => setForm({ ...form, personId })} />
                    : <input className={field} aria-label="Name of the person giving" placeholder="Name of the person giving" maxLength={150}
                        value={form.payerName} onChange={(e) => setForm({ ...form, payerName: e.target.value })} />}
                </div>
              </div>
              <div className="sm:col-span-2">
                <label className={label} htmlFor="c-note">Note <span className="font-normal text-gray-400">(optional)</span></label>
                <input id="c-note" className={`${field} mt-1.5`} value={form.note} maxLength={500} onChange={(e) => setForm({ ...form, note: e.target.value })} />
              </div>
            </div>
            <div className="flex flex-wrap items-center justify-between gap-3 border-t border-gray-100 bg-gray-50/70 px-5 py-4 sm:px-6">
              <p className="text-xs text-gray-500">The amount is filled in from the usual figure and can be changed.</p>
              <div className="flex gap-2">
                <button type="button" className={btn.secondary} onClick={() => { setShowForm(false); setForm(EMPTY); }}>Cancel</button>
                <button type="submit" className={btn.primary} disabled={!valid || save.isPending}>{form.id ? 'Save changes' : 'Add entry'}</button>
              </div>
            </div>
          </form>
        )}

        <div className={table.wrap}>
          <div className="relative overflow-x-auto">
            <table className="min-w-full text-sm">
              <thead className={table.head}>
                <tr>
                  <th className={table.th}>Date</th><th className={table.th}>For</th><th className={table.th}>From</th>
                  <th className={`${table.th} text-right`}>Amount</th><th className={`${table.th} text-right`}>Paid</th>
                  <th className={`${table.th} text-right`}>Balance</th><th className={table.th}>Status</th>
                  {canCollect && <th className={`${table.th} text-right`}><span className="sr-only">Actions</span></th>}
                </tr>
              </thead>
              <tbody className={table.body}>
                {list.isLoading && <tr><td colSpan={columns} className={table.empty}>Loading…</td></tr>}
                {!list.isLoading && rows.length === 0 && (
                  <tr><td colSpan={columns} className={table.empty}>
                    <div className="font-medium text-gray-900">Nothing recorded for this year yet</div>
                    <div className="mt-1">{canCollect ? 'Use "Add an entry" when a family sponsors a thaali day or gives hoob.' : 'The treasurer adds these as they come in.'}</div>
                  </td></tr>
                )}
                {rows.map((c) => (
                  <Fragment key={c.id}>
                    <tr className={`${table.row} cursor-pointer ${openRow === c.id ? 'bg-purple-50/50' : ''}`} onClick={() => setOpenRow(openRow === c.id ? null : c.id)}>
                      <td className={`${table.td} whitespace-nowrap tabular-nums text-gray-600`}>{dateText(c.forDate)}</td>
                      <td className={`${table.td} min-w-[12rem] font-medium text-gray-900`}>
                        <button type="button" className="text-left hover:text-purple-800 focus-visible:outline focus-visible:outline-2 focus-visible:outline-purple-600" aria-expanded={openRow === c.id}
                          onClick={(e) => { e.stopPropagation(); setOpenRow(openRow === c.id ? null : c.id); }}>
                          {c.typeName}
                        </button>
                        {c.note && <div className="text-xs font-normal text-gray-500">{c.note}</div>}
                      </td>
                      <td className={table.td}>
                        {c.personId
                          ? <Link className="text-gray-900 hover:text-purple-800 hover:underline" onClick={(e) => e.stopPropagation()} to={`/admin/finance/fmb/family/${c.personId}?year=${yearId}`}>{c.name}</Link>
                          : <span className="text-gray-900">{c.name}</span>}
                      </td>
                      <td className={`${table.td} text-right tabular-nums`}>{money(c.amount)}</td>
                      <td className={`${table.td} text-right tabular-nums text-gray-700`}>{money(c.paid)}</td>
                      <td className={`${table.td} text-right font-semibold tabular-nums ${c.balance > 0 ? 'text-gray-900' : 'text-gray-400'}`}>{money(c.balance)}</td>
                      <td className={table.td}><StatusPill tone={STATUS_TONE[c.status]}>{STATUS_TEXT[c.status]}</StatusPill></td>
                      {canCollect && (
                        <td className="px-4 py-2" onClick={(e) => e.stopPropagation()}>
                          <div className="flex items-center justify-end gap-1">
                            <button type="button" className={iconAction('purple')} title="Change this entry" aria-label={`Change ${c.typeName} from ${c.name}`} onClick={() => edit(c)}><EditIcon /></button>
                            {removing === c.id ? (
                              <button type="button" className={`${btn.danger} px-2.5 py-1 text-xs`} onClick={() => remove.mutate(c.id)} disabled={remove.isPending}>Remove?</button>
                            ) : (
                              <button type="button" className={iconAction('red')} title="Remove this entry" aria-label={`Remove ${c.typeName} from ${c.name}`} onClick={() => setRemoving(c.id)}><TrashIcon /></button>
                            )}
                          </div>
                        </td>
                      )}
                    </tr>
                    {openRow === c.id && (
                      <tr>
                        <td colSpan={columns} className="bg-gray-50/70 px-4 py-4 sm:px-6">
                          <div className="space-y-4">
                            {canCollect && c.balance > 0 && (
                              <div className={`${card} p-5`}>
                                <h3 className="mb-4 font-semibold text-gray-900">Record a payment</h3>
                                <PaymentForm yearId={yearId!} targets={[{ key: `c${c.id}`, kind: 'OTHER', contributionId: c.id, label: c.typeName, balance: c.balance }]}
                                  onSaved={(total) => { setSaved(`Payment of ${money(total)} recorded.`); refresh(); }} />
                              </div>
                            )}
                            <div className={table.wrap}>
                              <PaymentHistory payments={c.payments} canVoid={canCollect} showFor={false} onChanged={() => { setSaved('Payment voided.'); refresh(); }} />
                            </div>
                          </div>
                        </td>
                      </tr>
                    )}
                  </Fragment>
                ))}
              </tbody>
            </table>
          </div>
        </div>
        <p className="text-xs text-gray-500">Select a row to see its payments{canCollect ? ' or record one' : ''}.</p>
      </div>
    </FinanceShell>
  );
}

function Tile({ label: text, value }: { label: string; value: string }) {
  return (
    <div className="px-4 py-4 sm:px-5">
      <div className="text-xs font-medium uppercase tracking-wide text-gray-500">{text}</div>
      <div className="mt-1 text-xl font-semibold tracking-tight tabular-nums text-gray-900 sm:text-2xl">{value}</div>
    </div>
  );
}

/** Search the heads of family by name or ITS and pick one. */
export function FamilyPicker({ families, chosen, onPick }: { families: FamilyRow[]; chosen: FamilyRow | null; onPick: (id: number | null) => void }) {
  const [search, setSearch] = useState('');
  const matches = useMemo(() => {
    const term = search.trim().toLowerCase();
    if (term.length < 2) return [];
    return families.filter((f) => f.name.toLowerCase().includes(term) || f.itsNumber.startsWith(term)).slice(0, 6);
  }, [families, search]);

  if (chosen) {
    return (
      <div className="flex h-11 items-center justify-between gap-2 rounded-xl border border-gray-300 bg-gray-50 px-3">
        <span className="truncate text-gray-900">{chosen.name} <span className="text-sm tabular-nums text-gray-500">· ITS {chosen.itsNumber}</span></span>
        <button type="button" className={btn.quiet} onClick={() => onPick(null)}>Change</button>
      </div>
    );
  }
  return (
    <div>
      <div className="relative">
        <SearchIcon className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-gray-400" />
        <input type="search" className={`${field} pl-9`} aria-label="Find the family" placeholder="Family name or ITS number" value={search}
          onChange={(e) => setSearch(e.target.value)} autoComplete="off" />
      </div>
      {matches.length > 0 && (
        <ul className="mt-2 divide-y divide-gray-100 overflow-hidden rounded-xl border border-gray-200 bg-white">
          {matches.map((f) => (
            <li key={f.personId}>
              <button type="button" className="flex w-full items-center justify-between gap-3 px-3 py-2.5 text-left text-sm hover:bg-purple-50/60"
                onClick={() => { onPick(f.personId); setSearch(''); }}>
                <span className="font-medium text-gray-900">{f.name}</span>
                <span className="tabular-nums text-gray-500">ITS {f.itsNumber}</span>
              </button>
            </li>
          ))}
        </ul>
      )}
      {search.trim().length >= 2 && matches.length === 0 && <p className="mt-2 text-sm text-gray-500">No family matches.</p>}
    </div>
  );
}
