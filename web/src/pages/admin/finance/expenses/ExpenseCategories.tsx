import { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { api } from '../../../../api/client';
import { FundCode, useFund } from '../../../../lib/finance';
import { ExpenseCategory } from '../../../../lib/expenses';
import { errMsg } from '../../../../lib/webinars';
import { ConfirmDialog, Notice, PlusIcon, StatusPill, btn, field, label, table } from '../ui';
import ExpenseShell, { FinanceLocked, fundShortName, useRouteFund } from './ExpenseShell';

type Fund = ReturnType<typeof useFund>;

/** The categories a fund's expenses are filed under. Read-only for people who may not set them up. */
export default function ExpenseCategories() {
  const code = useRouteFund();
  const fund = useFund(code ?? 'FMB');
  if (!code) return <FinanceLocked title="Finance" message="Page not found." />;
  return (
    <ExpenseShell fund={fund} title="Expense categories"
      subtitle="What shoppers choose from when they say what a receipt was for, most used first.">
      <CategoriesBody fund={fund} />
    </ExpenseShell>
  );
}

function CategoriesBody({ fund }: { fund: Fund }) {
  const code = fund.code;
  const d = fund.department;
  const canSetup = !!d?.canSetupExpenses;
  const qc = useQueryClient();
  const list = useQuery<ExpenseCategory[]>({
    queryKey: ['finance-expense-categories', code],
    queryFn: async () => (await api.get(`/finance/${code}/expense-categories`)).data,
    enabled: !!d,
    retry: false,
  });

  const [name, setName] = useState('');
  const [adding, setAdding] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);

  /** Every list a category shows in: this screen, the review screen, and both receipt forms. */
  const refresh = () => {
    qc.invalidateQueries({ queryKey: ['finance-expense-categories', code] });
    qc.invalidateQueries({ queryKey: ['finance-expense-options', code] });
    qc.invalidateQueries({ queryKey: ['expenses-options'] });
  };

  const add = async () => {
    setAdding(true);
    setError(null);
    setDone(null);
    try {
      const c: ExpenseCategory = (await api.post(`/finance/${code}/expense-categories`, { name: name.trim() })).data;
      setName('');
      setDone(`Added ${c.name}.`);
      refresh();
    } catch (e) {
      setError(errMsg(e));
    } finally {
      setAdding(false);
    }
  };

  if (list.isLoading) return <div className="h-64 animate-pulse rounded-2xl bg-gray-200" aria-busy="true" aria-label="Loading" />;
  if (list.error) return <Notice tone="error">{errMsg(list.error)}</Notice>;
  const cats = list.data ?? [];

  return (
    <div className="space-y-4">
      {done && <Notice tone="success">{done}</Notice>}

      {canSetup ? (
        <form className="flex flex-wrap items-end gap-3" onSubmit={(e) => { e.preventDefault(); if (name.trim() && !adding) add(); }}>
          <div className="min-w-0 flex-1 basis-56">
            <label htmlFor="cat-new" className={label}>New category</label>
            <input id="cat-new" className={`${field} mt-1`} maxLength={60} value={name} onChange={(e) => setName(e.target.value)}
              placeholder="For example, Paper goods" />
          </div>
          <button type="submit" className={`${btn.primary} min-h-[44px]`} disabled={!name.trim() || adding}>
            <PlusIcon /> Add a category
          </button>
        </form>
      ) : (
        <Notice>You can look at the {fundShortName(code)} categories here, but not change them.</Notice>
      )}
      {error && <Notice tone="error">{error}</Notice>}

      <div className={table.wrap}>
        <div className="relative overflow-x-auto">
          <table className="min-w-full text-sm">
            <thead className={table.head}>
              <tr>
                <th className={table.th}>Category</th>
                <th className={`${table.th} text-right`}>Uses</th>
                {canSetup && <th className={`${table.th} text-right`}><span className="sr-only">Actions</span></th>}
              </tr>
            </thead>
            <tbody className={table.body}>
              {cats.length === 0 && <tr><td colSpan={canSetup ? 3 : 2} className={table.empty}>No categories yet.</td></tr>}
              {cats.map((c) => (
                <CategoryRow key={c.id} category={c} code={code} canSetup={canSetup}
                  onChanged={(message) => { setDone(message); setError(null); refresh(); }} />
              ))}
            </tbody>
          </table>
        </div>
      </div>
      <p className="text-xs text-gray-500">
        A retired category stays on the expenses already filed under it, but shoppers no longer see it. A category can be removed only while nothing uses it.
      </p>
    </div>
  );
}

function CategoryRow({ category: c, code, canSetup, onChanged }: {
  category: ExpenseCategory; code: FundCode; canSetup: boolean; onChanged: (message: string) => void;
}) {
  const [renaming, setRenaming] = useState(false);
  const [name, setName] = useState(c.name);
  const [removing, setRemoving] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const run = async (work: () => Promise<unknown>, message: string) => {
    setBusy(true);
    setError(null);
    try {
      await work();
      setRenaming(false);
      setRemoving(false);
      onChanged(message);
    } catch (e) {
      setError(errMsg(e));
    } finally {
      setBusy(false);
    }
  };

  const save = (patch: { name?: string; active?: boolean }, message: string) =>
    run(() => api.put(`/finance/${code}/expense-categories/${c.id}`, { name: patch.name ?? c.name, active: patch.active ?? c.active }), message);
  const remove = () => run(() => api.delete(`/finance/${code}/expense-categories/${c.id}`), `Removed ${c.name}.`);

  const actions = 'min-h-[44px] px-2';
  return (
    <tr className={c.active ? table.row : 'bg-gray-50/60'}>
      <td className={table.td}>
        {renaming ? (
          <form className="flex flex-wrap items-end gap-2" onSubmit={(e) => {
            e.preventDefault();
            if (name.trim() && !busy) save({ name: name.trim() }, `Renamed ${c.name} to ${name.trim()}.`);
          }}>
            <div className="min-w-0 flex-1 basis-40">
              <label htmlFor={`cat-${c.id}`} className="sr-only">New name for {c.name}</label>
              <input id={`cat-${c.id}`} className={field} maxLength={60} value={name} autoFocus onChange={(e) => setName(e.target.value)} />
            </div>
            <button type="submit" className={`${btn.primary} min-h-[44px]`} disabled={busy || !name.trim()}>Save</button>
            <button type="button" className={`${btn.secondary} min-h-[44px]`} disabled={busy}
              onClick={() => { setRenaming(false); setName(c.name); setError(null); }}>Cancel</button>
          </form>
        ) : (
          <div className="flex flex-wrap items-center gap-2">
            <span className={`font-medium ${c.active ? 'text-gray-900' : 'text-gray-500'}`}>{c.name}</span>
            {!c.active && <StatusPill tone="gray">Retired</StatusPill>}
            {c.system && <span className="text-xs text-gray-500">Built in</span>}
          </div>
        )}
        {error && !removing && <p className="mt-1 text-sm text-red-700" role="alert">{error}</p>}
      </td>
      <td className={`${table.td} text-right tabular-nums text-gray-700`}>{c.uses}</td>
      {canSetup && (
        <td className="px-4 py-1 text-right">
          {!c.system && !renaming && (
            <div className="flex flex-wrap justify-end gap-x-2">
              <button type="button" className={`${btn.quiet} ${actions}`} disabled={busy} onClick={() => { setRenaming(true); setError(null); }}>
                Rename<span className="sr-only"> {c.name}</span>
              </button>
              {c.active ? (
                <button type="button" className={`${btn.quiet} ${actions}`} disabled={busy} onClick={() => save({ active: false }, `Retired ${c.name}.`)}>
                  Retire<span className="sr-only"> {c.name}</span>
                </button>
              ) : (
                <button type="button" className={`${btn.quiet} ${actions}`} disabled={busy} onClick={() => save({ active: true }, `Brought back ${c.name}.`)}>
                  Bring back<span className="sr-only"> {c.name}</span>
                </button>
              )}
              {c.uses === 0 && (
                <button type="button" className={`${btn.quiet} ${actions} text-red-700 hover:text-red-800`} disabled={busy}
                  onClick={() => { setRemoving(true); setError(null); }}>
                  Remove<span className="sr-only"> {c.name}</span>
                </button>
              )}
            </div>
          )}
          {removing && (
            <ConfirmDialog title={`Remove ${c.name}?`} confirmText="Remove" tone="danger" busy={busy} error={error}
              onConfirm={remove} onCancel={() => { setRemoving(false); setError(null); }}>
              Nothing uses it yet, so it goes for good. Shoppers will no longer see it.
            </ConfirmDialog>
          )}
        </td>
      )}
    </tr>
  );
}
