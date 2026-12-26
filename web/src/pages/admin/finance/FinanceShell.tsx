import { ReactNode } from 'react';
import { Link, NavLink, Navigate } from 'react-router-dom';
import { errMsg } from '../../../lib/webinars';
import { useQuery } from '@tanstack/react-query';
import { api } from '../../../api/client';
import { FinanceDepartment, useChecksDue, useFmb } from '../../../lib/finance';
import { CalendarIcon, CountBadge, LockIcon, btn, card } from './ui';
import { FinanceLocked, FundSwitch, YearPicker } from './expenses/ExpenseShell';

type Fmb = ReturnType<typeof useFmb>;

function Skeleton() {
  return (
    <div className="mx-auto max-w-6xl animate-pulse space-y-4" aria-busy="true" aria-label="Loading">
      <div className="h-8 w-56 rounded-lg bg-gray-200" />
      <div className="h-10 rounded-lg bg-gray-200" />
      <div className="h-40 rounded-2xl bg-gray-200" />
    </div>
  );
}

/**
 * Wraps every FMB income route. The page is not mounted, so none of its income queries run, until
 * the departments are known; someone who may not see FMB income (a secretary) goes to Expenses.
 */
export function IncomeRoute({ children }: { children: ReactNode }) {
  const departments = useQuery<FinanceDepartment[]>({
    queryKey: ['finance-departments'],
    queryFn: async () => (await api.get('/finance/departments')).data,
    retry: false,
  });
  if (departments.isLoading) return <Skeleton />;
  if (departments.error) return <FinanceLocked title="FMB Takhmeen" message={errMsg(departments.error)} />;
  const d = departments.data?.find((x) => x.code === 'FMB');
  if (!d) return <FinanceLocked title="FMB Finance" message="You do not have access to this." />;
  if (!(d.hasIncome && d.canSeeIncome)) return <Navigate to="/admin/finance/fmb/expenses" replace />;
  return <>{children}</>;
}

/**
 * The frame every FMB finance screen sits in: title, tabs, the year picker, and the messages for
 * "you may not open this" and "there is no year yet".
 */
export default function FinanceShell({ fmb, title, subtitle, needsYear = true, children }: {
  fmb: Fmb; title: string; subtitle?: string; needsYear?: boolean; children: ReactNode;
}) {
  const tab = ({ isActive }: { isActive: boolean }) =>
    `-mb-px whitespace-nowrap border-b-2 px-1 pb-3 pt-1 text-sm font-medium transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-purple-600 ${
      isActive ? 'border-purple-700 text-purple-800' : 'border-transparent text-gray-500 hover:border-gray-300 hover:text-gray-800'}`;
  const q = fmb.year ? `?year=${fmb.year.id}` : '';
  const checksDue = useChecksDue(!!fmb.department?.canSeeIncome);

  if (fmb.isLoading) {
    return (
      <div className="mx-auto max-w-6xl animate-pulse space-y-4" aria-busy="true" aria-label="Loading">
        <div className="h-8 w-56 rounded-lg bg-gray-200" />
        <div className="h-10 rounded-lg bg-gray-200" />
        <div className="h-40 rounded-2xl bg-gray-200" />
      </div>
    );
  }

  if (fmb.error) {
    const message = errMsg(fmb.error);
    const passwordNeeded = message.toLowerCase().includes('change your password');
    return (
      <div className={`${card} mx-auto mt-6 max-w-lg p-8 text-center`}>
        <span className="mx-auto flex h-12 w-12 items-center justify-center rounded-full bg-amber-50 text-amber-700 ring-1 ring-inset ring-amber-200">
          <LockIcon className="h-6 w-6" />
        </span>
        <h1 className="mt-4 text-lg font-semibold text-gray-900">FMB Takhmeen</h1>
        <p className="mt-2 text-sm text-gray-700">{message}</p>
        {passwordNeeded && (
          <>
            <p className="mt-2 text-sm text-gray-500">
              These screens show every family's figures, so they open only after you have set a password of your own.
            </p>
            <Link to="/profile" className={`${btn.primary} mt-5`}>Change my password</Link>
          </>
        )}
      </div>
    );
  }

  // A secretary sees FMB expenses but not its income: send them to the expenses.
  if (fmb.department && !(fmb.department.hasIncome && fmb.department.canSeeIncome)) {
    return <Navigate to="/admin/finance/fmb/expenses" replace />;
  }

  return (
    <div className="mx-auto max-w-6xl">
      <header className="mb-5 flex flex-wrap items-end justify-between gap-4">
        <div className="min-w-0">
          <div className="flex items-center gap-2 text-xs font-semibold uppercase tracking-wider text-purple-700">
            FMB Finance <span className="text-gray-300" aria-hidden="true">/</span> Faiz ul Mawaid il Burhaniyah
          </div>
          <h1 className="mt-1 text-2xl font-bold tracking-tight text-gray-900">{title}</h1>
          {subtitle && <p className="mt-1 text-sm text-gray-500">{subtitle}</p>}
        </div>
        <div className="flex flex-wrap items-center gap-3">
          <FundSwitch fund={fmb} current="income" />
          <YearPicker fund={fmb} />
        </div>
      </header>

      <nav className="mb-6 flex gap-6 overflow-x-auto border-b border-gray-200" aria-label="FMB Finance sections">
        <NavLink to={`/admin/finance/fmb${q}`} end className={tab}>Takhmeen list</NavLink>
        {fmb.department?.canPledge && <NavLink to={`/admin/finance/fmb/entry${q}`} className={tab}>Takhmeen Form</NavLink>}
        <NavLink to={`/admin/finance/fmb/checks${q}`} className={tab}>
          Post-dated checks
          <CountBadge count={checksDue?.count ?? 0} label={`${checksDue?.count ?? 0} ready to deposit`} />
        </NavLink>
        <NavLink to={`/admin/finance/fmb/contributions${q}`} className={tab}>Fateha thaali and hoob</NavLink>
        <NavLink to={`/admin/finance/fmb/summary${q}`} className={tab}>Summary</NavLink>
        {fmb.department?.canCollect && <NavLink to={`/admin/finance/fmb/reminders${q}`} className={tab}>Reminders</NavLink>}
        {fmb.department?.canManage && <NavLink to={`/admin/finance/fmb/years${q}`} className={tab}>Years</NavLink>}
        {fmb.department?.canManage && <NavLink to={`/admin/finance/fmb/import${q}`} className={tab}>Import</NavLink>}
      </nav>

      {needsYear && !fmb.year ? (
        <div className={`${card} px-6 py-14 text-center`}>
          <span className="mx-auto flex h-12 w-12 items-center justify-center rounded-full bg-purple-50 text-purple-700 ring-1 ring-inset ring-purple-100">
            <CalendarIcon className="h-6 w-6" />
          </span>
          <p className="mt-4 font-semibold text-gray-900">No FMB year has been set up yet</p>
          <p className="mt-1 text-sm text-gray-500">
            {fmb.department?.canManage
              ? 'Create the year, then open it so Janab can start takhmeen.'
              : 'Ask the Super Admin to create and open the year.'}
          </p>
          {fmb.department?.canManage && <Link className={`${btn.primary} mt-5`} to="/admin/finance/fmb/years">Set up a year</Link>}
        </div>
      ) : children}

      <p className="mt-6 flex items-center gap-1.5 text-xs text-gray-400">
        <LockIcon className="h-3.5 w-3.5" />
        Visible only to Janab, the FMB treasurer and the Super Admin.
      </p>
    </div>
  );
}
