import { useEffect, useMemo, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '../../../api/client';
import { FamiliesResponse, FamilyRow, money, ruleAmount, ruleText, unitsText, useFmb } from '../../../lib/finance';
import { errMsg } from '../../../lib/webinars';
import FinanceShell from './FinanceShell';
import { ArrowRightIcon, Avatar, CheckIcon, MinusIcon, Notice, PlusIcon, ProgressBar, SearchIcon, StatusPill, btn, card, field, label } from './ui';

const ZABIHAT_CHOICES = [53, 72, 106, 144];

/** Janab's screen: one family at a time, large controls, made for a tablet. */
export default function FmbTakhmeenEntry() {
  const fmb = useFmb();
  const qc = useQueryClient();
  const [params, setParams] = useSearchParams();
  const [search, setSearch] = useState('');
  const [units, setUnits] = useState(1);
  const [custom, setCustom] = useState(false);
  const [amount, setAmount] = useState('');
  const [reason, setReason] = useState('');
  const [zabihat, setZabihat] = useState('');
  const [note, setNote] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [saved, setSaved] = useState<string | null>(null);
  const [confirmRemove, setConfirmRemove] = useState(false);

  const yearId = fmb.year?.id;
  const { data } = useQuery<FamiliesResponse>({
    queryKey: ['finance-families', yearId],
    queryFn: async () => (await api.get(`/finance/FMB/years/${yearId}/families`)).data,
    enabled: !!yearId,
  });

  const familyId = Number(params.get('family')) || null;
  const family = data?.families.find((f) => f.personId === familyId) ?? null;
  const pick = (id: number | null) => {
    const next = new URLSearchParams(params);
    if (id) next.set('family', String(id)); else next.delete('family');
    setParams(next, { replace: true });
    setSearch('');
    setError(null);
    setConfirmRemove(false);
  };

  // Load the chosen family's current figures into the form.
  useEffect(() => {
    if (!family || !fmb.year) return;
    const t = family.takhmeen;
    const followsRule = t !== null && t.units !== null && ruleAmount(fmb.year, t.units) === t.amount;
    if (t && !followsRule) {
      setCustom(true);
      setUnits(t.units !== null && Number.isInteger(t.units) && t.units >= 1 ? t.units : 1);
      setAmount(String(t.amount));
      setReason(t.overrideReason ?? '');
    } else {
      setCustom(false);
      const start = t?.units ?? family.lastYearTakhmeen?.units ?? 1;
      setUnits(Number.isInteger(start) && start >= 1 ? start : 1);
      setAmount('');
      setReason('');
    }
    setZabihat(family.zabihat ? String(family.zabihat.amount) : '');
    setNote(t?.note ?? '');
    // Only when a different family is chosen, not on every refetch.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [family?.personId, fmb.year?.id]);

  const matches = useMemo(() => {
    const term = search.trim().toLowerCase();
    if (term.length < 2) return [];
    return (data?.families ?? [])
      .filter((f) => f.name.toLowerCase().includes(term) || f.itsNumber.startsWith(term))
      .slice(0, 8);
  }, [data, search]);

  const nextNotDone = (after: FamilyRow | null) => {
    const list = data?.families ?? [];
    const start = after ? list.findIndex((f) => f.personId === after.personId) + 1 : 0;
    return [...list.slice(start), ...list.slice(0, start)].find((f) => f.status === 'NOT_DONE' && f.personId !== after?.personId) ?? null;
  };

  const calculated = fmb.year ? ruleAmount(fmb.year, units) : null;
  const finalAmount = custom ? Number(amount) : calculated;
  const amountValid = custom ? amount.trim() !== '' && Number(amount) >= 0 && reason.trim() !== '' : calculated !== null;
  const zabihatValid = zabihat.trim() === '' || Number(zabihat) >= 0;

  const save = useMutation({
    mutationFn: async () => {
      const base = `/finance/FMB/years/${yearId}/families/${family!.personId}/pledges`;
      await api.put(`${base}/TAKHMEEN`, custom
        ? { units: null, amount: Number(amount), overrideReason: reason.trim(), note }
        : { units, amount: calculated, note });
      if (zabihat.trim() !== '' && Number(zabihat) > 0) {
        await api.put(`${base}/ZABIHAT`, { amount: Number(zabihat) });
      } else if (family!.zabihat) {
        await api.delete(`${base}/ZABIHAT`);
      }
    },
    onSuccess: async () => {
      const done = family!;
      setSaved(`Saved: ${done.name}, ${money(finalAmount)}.`);
      setError(null);
      await qc.invalidateQueries({ queryKey: ['finance-families', yearId] });
      pick(nextNotDone(done)?.personId ?? null);
    },
    onError: (e) => { setError(errMsg(e)); setSaved(null); },
  });

  const remove = useMutation({
    mutationFn: async () => api.delete(`/finance/FMB/years/${yearId}/families/${family!.personId}/pledges/TAKHMEEN`),
    onSuccess: async () => {
      setConfirmRemove(false);
      setSaved(`Takhmeen removed for ${family!.name}.`);
      await qc.invalidateQueries({ queryKey: ['finance-families', yearId] });
    },
    onError: (e) => setError(errMsg(e)),
  });

  const step = 'flex h-12 w-12 items-center justify-center rounded-full border border-gray-300 bg-white text-gray-700 shadow-sm transition-colors hover:border-purple-400 hover:text-purple-700 disabled:cursor-not-allowed disabled:opacity-40 focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-purple-600';
  const open = fmb.year?.status === 'OPEN';
  const upNext = (data?.families ?? []).filter((f) => f.status === 'NOT_DONE' && f.personId !== family?.personId).slice(0, 5);
  const zabihatAmount = zabihat.trim() !== '' && Number(zabihat) > 0 ? Number(zabihat) : 0;
  const last = family?.lastYearTakhmeen ?? null;

  return (
    <FinanceShell fmb={fmb} title="Takhmeen Form" subtitle="One family at a time. Each takhmeen is saved before the next family opens.">
      {!fmb.department?.canPledge ? (
        <Notice>Only Janab can record takhmeen.</Notice>
      ) : !open ? (
        <Notice tone="warn" title={fmb.year?.status === 'DRAFT' ? 'This year has not been opened yet.' : 'This year is closed.'}>
          Takhmeen can be recorded only while the year is open.
        </Notice>
      ) : (
        <div className="grid grid-cols-1 items-start gap-5 xl:grid-cols-[20rem_minmax(0,1fr)]">
          <aside className={`space-y-4 xl:order-1 ${family ? 'order-2' : 'order-1'}`}>
            {data && (
              <div className={`${card} p-5`}>
                <div className="flex items-baseline justify-between gap-2">
                  <div>
                    <span className="text-2xl font-semibold tracking-tight tabular-nums text-gray-900">{data.totals.done}</span>
                    <span className="ml-1.5 text-sm text-gray-500">of {data.totals.families} families done</span>
                  </div>
                </div>
                <ProgressBar done={data.totals.done} total={data.totals.families} className="mt-3" />
                <div className="mt-3 flex items-baseline justify-between text-sm">
                  <span className="text-gray-500">Pledged so far</span>
                  <span className="font-semibold tabular-nums text-gray-900">{money(data.totals.takhmeenTotal)}</span>
                </div>
              </div>
            )}

            <div className={`${card} p-5`}>
              <label className={label} htmlFor="family-search">Find a family</label>
              <div className="relative mt-1.5">
                <SearchIcon className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-gray-400" />
                <input id="family-search" type="search" className={`${field} pl-9`} placeholder="Name or ITS number" value={search}
                  onChange={(e) => setSearch(e.target.value)} autoComplete="off" />
              </div>
              {matches.length > 0 && (
                <ul className="mt-2 divide-y divide-gray-100 overflow-hidden rounded-xl border border-gray-200">
                  {matches.map((f) => <li key={f.personId}><FamilyButton family={f} onPick={pick} /></li>)}
                </ul>
              )}
              {search.trim().length >= 2 && matches.length === 0 && <p className="mt-2 text-sm text-gray-500">No family matches.</p>}
              {search.trim().length < 2 && (
                <>
                  <div className="mt-4 text-xs font-semibold uppercase tracking-wider text-gray-500">Not done yet</div>
                  {upNext.length > 0 ? (
                    <ul className="mt-2 divide-y divide-gray-100 overflow-hidden rounded-xl border border-gray-200">
                      {upNext.map((f) => <li key={f.personId}><FamilyButton family={f} onPick={pick} /></li>)}
                    </ul>
                  ) : data && !nextNotDone(null) ? (
                    <p className="mt-2 flex items-center gap-1.5 text-sm font-medium text-emerald-700"><CheckIcon /> Every family has been done</p>
                  ) : (
                    <p className="mt-2 text-sm text-gray-500">No other families are waiting.</p>
                  )}
                </>
              )}
            </div>
          </aside>

          <div className={`min-w-0 space-y-4 xl:order-2 ${family ? 'order-1' : 'order-2'}`}>
            {saved && <Notice tone="success">{saved}</Notice>}
            {error && <Notice tone="error">{error}</Notice>}

            {!family && (
              <div className={`${card} px-6 py-14 text-center`}>
                <span className="mx-auto flex h-12 w-12 items-center justify-center rounded-full bg-purple-50 text-purple-700 ring-1 ring-inset ring-purple-100">
                  <SearchIcon className="h-6 w-6" />
                </span>
                <p className="mt-4 font-semibold text-gray-900">Choose a family to begin</p>
                <p className="mt-1 text-sm text-gray-500">Search by name or ITS number, or start with the next family not done yet.</p>
                {data && nextNotDone(null) && (
                  <button type="button" className={`${btn.primary} mt-5`} onClick={() => pick(nextNotDone(null)?.personId ?? null)}>
                    Next family not done yet <ArrowRightIcon />
                  </button>
                )}
              </div>
            )}

            {family && fmb.year && (
              <div className={`${card} overflow-hidden`}>
                <div className="flex flex-wrap items-center justify-between gap-4 border-b border-gray-100 px-5 py-4 sm:px-6">
                  <div className="flex min-w-0 items-center gap-3">
                    <Avatar name={family.name} size="lg" />
                    <div className="min-w-0">
                      <h2 className="truncate text-xl font-semibold tracking-tight text-gray-900">{family.name}</h2>
                      <div className="text-sm tabular-nums text-gray-500">ITS {family.itsNumber}</div>
                    </div>
                  </div>
                  {family.takhmeen
                    ? <StatusPill tone="green">Done · {money(family.takhmeen.amount)}</StatusPill>
                    : <StatusPill tone="gray">Not done yet</StatusPill>}
                </div>

                <div className="space-y-6 px-5 py-5 sm:px-6">
                  <div className="flex flex-wrap items-baseline justify-between gap-x-4 gap-y-1 rounded-xl bg-gray-50 px-4 py-3 text-sm">
                    <span className="font-medium text-gray-500">{data?.previousYearLabel ?? 'Last year'}</span>
                    {last ? (
                      <span className="text-gray-700">
                        {last.units === null ? 'A set amount' : `${unitsText(last.units)} ${last.units === 1 ? 'unit' : 'units'}`}
                        <span className="mx-2 text-gray-300" aria-hidden="true">·</span>
                        <span className="font-semibold tabular-nums text-gray-900">{money(last.amount)}</span>
                      </span>
                    ) : <span className="text-gray-500">No takhmeen on record</span>}
                  </div>

                  <div className="rounded-2xl border border-purple-100 bg-purple-50/50 p-5">
                    {!custom ? (
                      <div className="flex flex-wrap items-center justify-between gap-6">
                        <div>
                          <div className="text-xs font-semibold uppercase tracking-wider text-gray-500">Units this year</div>
                          <div className="mt-2 flex items-center gap-4">
                            <button type="button" className={step} onClick={() => setUnits((u) => Math.max(1, u - 1))} disabled={units <= 1} aria-label="One unit fewer"><MinusIcon className="h-5 w-5" /></button>
                            <span className="w-12 text-center text-4xl font-bold tabular-nums text-gray-900" aria-live="polite">{units}</span>
                            <button type="button" className={step} onClick={() => setUnits((u) => Math.min(99, u + 1))} aria-label="One unit more"><PlusIcon className="h-5 w-5" /></button>
                          </div>
                        </div>
                        <div className="text-right">
                          <div className="text-xs font-semibold uppercase tracking-wider text-gray-500">Takhmeen</div>
                          <div className="mt-1 text-4xl font-bold tracking-tight tabular-nums text-purple-900">{money(calculated)}</div>
                          <div className="mt-0.5 text-sm tabular-nums text-gray-500">
                            {units === 1 ? `1 unit at ${money(fmb.year.firstUnitRate)}` : `${units} × ${money(fmb.year.multiUnitRate)}`}
                          </div>
                        </div>
                      </div>
                    ) : (
                      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
                        <div>
                          <label className={label} htmlFor="takhmeen-amount">Takhmeen amount</label>
                          <div className="relative mt-1.5">
                            <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-gray-400">$</span>
                            <input id="takhmeen-amount" className={`${field} pl-7 text-lg font-semibold tabular-nums`} inputMode="decimal" value={amount}
                              onChange={(e) => setAmount(e.target.value.replace(/[^0-9.]/g, ''))} placeholder="500" />
                          </div>
                        </div>
                        <div>
                          <label className={label} htmlFor="takhmeen-reason">Reason</label>
                          <input id="takhmeen-reason" className={`${field} mt-1.5`} value={reason} maxLength={255} onChange={(e) => setReason(e.target.value)} placeholder="e.g. As agreed with the family" />
                          {amount.trim() !== '' && reason.trim() === '' && (
                            <p className="mt-1.5 text-xs text-amber-700">Add a short reason for an amount that is different from the unit rule.</p>
                          )}
                        </div>
                      </div>
                    )}
                    <div className="mt-4 flex flex-wrap items-center justify-between gap-2 border-t border-purple-100 pt-3">
                      <span className="text-xs text-gray-500">{ruleText(fmb.year)}</span>
                      {!custom
                        ? <button type="button" className={btn.quiet} onClick={() => { setCustom(true); setAmount(''); }}>Set a different amount</button>
                        : <button type="button" className={btn.quiet} onClick={() => { setCustom(false); setReason(''); }}>Use units instead</button>}
                    </div>
                  </div>

                  <div className="grid grid-cols-1 gap-5 sm:grid-cols-2">
                    <div>
                      <label className={label} htmlFor="zabihat">Zabihat <span className="font-normal text-gray-400">(optional)</span></label>
                      <div className="relative mt-1.5">
                        <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-gray-400">$</span>
                        <input id="zabihat" className={`${field} pl-7 tabular-nums`} inputMode="decimal" value={zabihat}
                          onChange={(e) => setZabihat(e.target.value.replace(/[^0-9.]/g, ''))} placeholder="Any amount" />
                      </div>
                      <div className="mt-2 flex flex-wrap gap-2">
                        {ZABIHAT_CHOICES.map((v) => (
                          <button key={v} type="button" onClick={() => setZabihat(String(v))} aria-pressed={zabihat === String(v)}
                            className={`rounded-full px-3 py-1 text-sm font-medium tabular-nums ring-1 ring-inset transition-colors ${zabihat === String(v) ? 'bg-purple-700 text-white ring-purple-700' : 'bg-white text-gray-700 ring-gray-300 hover:bg-gray-50'}`}>
                            ${v}
                          </button>
                        ))}
                      </div>
                    </div>
                    <div>
                      <label className={label} htmlFor="takhmeen-note">Note <span className="font-normal text-gray-400">(optional)</span></label>
                      <input id="takhmeen-note" className={`${field} mt-1.5`} value={note} maxLength={500} onChange={(e) => setNote(e.target.value)} placeholder="e.g. Will pay in 3 parts" />
                    </div>
                  </div>
                </div>

                <div className="flex flex-wrap items-center justify-between gap-3 border-t border-gray-100 bg-gray-50/70 px-5 py-4 sm:px-6">
                  <div className="text-sm text-gray-600">
                    {amountValid && (
                      <>Takhmeen <span className="font-semibold tabular-nums text-gray-900">{money(finalAmount)}</span>
                        {zabihatAmount > 0 && <> <span className="text-gray-300" aria-hidden="true">+</span> Zabihat <span className="font-semibold tabular-nums text-gray-900">{money(zabihatAmount)}</span></>}
                      </>
                    )}
                  </div>
                  <div className="flex flex-wrap items-center gap-2">
                    {family.takhmeen && (
                      <button type="button" onClick={() => (confirmRemove ? remove.mutate() : setConfirmRemove(true))} disabled={remove.isPending}
                        className={confirmRemove ? btn.danger : `${btn.secondary} border-transparent bg-transparent text-red-700 shadow-none hover:bg-red-50`}>
                        {confirmRemove ? 'Press again to remove' : 'Remove takhmeen'}
                      </button>
                    )}
                    <button type="button" onClick={() => pick(nextNotDone(family)?.personId ?? null)} className={btn.secondary}>Skip for now</button>
                    <button type="button" onClick={() => save.mutate()} disabled={!amountValid || !zabihatValid || save.isPending} className={`${btn.primary} px-5 py-2.5`}>
                      {save.isPending ? 'Saving…' : <>Save and next family <ArrowRightIcon /></>}
                    </button>
                  </div>
                </div>
              </div>
            )}
          </div>
        </div>
      )}
    </FinanceShell>
  );
}

function FamilyButton({ family, onPick }: { family: FamilyRow; onPick: (id: number) => void }) {
  return (
    <button type="button" onClick={() => onPick(family.personId)}
      className="flex w-full items-center gap-3 px-3 py-2.5 text-left transition-colors hover:bg-purple-50/60 focus-visible:bg-purple-50 focus-visible:outline-none">
      <Avatar name={family.name} />
      <span className="min-w-0 flex-1">
        <span className="block truncate text-sm font-medium text-gray-900">{family.name}</span>
        <span className="block text-xs tabular-nums text-gray-500">ITS {family.itsNumber}</span>
      </span>
      <span className={`text-sm tabular-nums ${family.takhmeen ? 'font-medium text-gray-900' : 'text-gray-400'}`}>{family.takhmeen ? money(family.takhmeen.amount) : ''}</span>
    </button>
  );
}
