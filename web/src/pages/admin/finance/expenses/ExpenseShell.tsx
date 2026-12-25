import { ReactNode } from 'react';
import { Link, NavLink, useParams } from 'react-router-dom';
import { FundCode, useExpenseCounts, useFund } from '../../../../lib/finance';
import { errMsg } from '../../../../lib/webinars';
import { CalendarIcon, CountBadge, LockIcon, Notice, StatusPill, YEAR_TONE, btn, card, yearStatusText } from '../ui';

type Fund = ReturnType<typeof useFund>;

const FUND_TEXT: Record<FundCode, { short: string; route: string; seenBy: string }> = {
  FMB: { short: 'FMB', route: 'fmb', seenBy: 'Visible only to Janab, the FMB treasurer, the FMB secretary and the Super Admin.' },
  NIYAZ: { short: 'Niyaz', route: 'niyaz', seenBy: 'Visible only to the Niyaz treasurer, the Niyaz secretary, Janab and the Super Admin.' },
};

export const fundShortName = (code: FundCode) => FUND_TEXT[code].short;

/** Where a fund's finance screens live: "/admin/finance/fmb" or "/admin/finance/niyaz". */
export const fundBase = (code: FundCode) => `/admin/finance/${FUND_TEXT[code].route}`;

/** The fund named by the ":fund" part of the address: fmb or niyaz. Null for anything else. */
export function useRouteFund(): FundCode | null {
  const { fund } = useParams();
  if (fund === 'fmb') return 'FMB';
  if (fund === 'niyaz') return 'NIYAZ';
  return null;
}

const focus = 'focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-purple-600';

/**
 * Income | Expenses, at the top right of a fund's finance screens. Shown only to people who see
 * the fund's income: everyone else has Expenses alone, so there is nothing to switch.
 */
export function FundSwitch({ fund, current }: { fund: Fund; current: 'income' | 'expenses' }) {
  const d = fund.department;
  if (!d || !d.hasIncome || !d.canSeeIncome) return null;
  const q = fund.year ? `?year=${fund.year.id}` : '';
  const item = (active: boolean) =>
    `inline-flex min-h-[44px] items-center rounded-md px-4 text-sm font-medium transition-colors ${focus} ${
      active ? 'bg-white text-gray-900 shadow-sm' : 'text-gray-600 hover:text-gray-900'}`;
  return (
    <nav className="inline-flex rounded-lg bg-gray-100 p-1" aria-label="Income or expenses">
      <Link to={`${fundBase(fund.code)}${q}`} className={item(current === 'income')} aria-current={current === 'income' ? 'page' : undefined}>Income</Link>
      <Link to={`${fundBase(fund.code)}/expenses${q}`} className={item(current === 'expenses')} aria-current={current === 'expenses' ? 'page' : undefined}>Expenses</Link>
    </nav>
  );
}

/** The year picker beside the switch: "FMB year 1448-49H  Open". */
export function YearPicker({ fund }: { fund: Fund }) {
  if (fund.years.length === 0) return null;
  const id = `${fund.code.toLowerCase()}-year`;
  return (
    <div className="flex items-center gap-2 rounded-xl border border-gray-200 bg-white py-1.5 pl-3 pr-2 shadow-sm">
      <CalendarIcon className="h-4 w-4 text-gray-400" />
      <label htmlFor={id} className="text-xs font-medium uppercase tracking-wide text-gray-500">{fundShortName(fund.code)} year</label>
      <select id={id} value={fund.year?.id ?? ''} onChange={(e) => fund.setYear(Number(e.target.value))}
        className="rounded-md border-0 bg-transparent py-1 pl-1 pr-7 text-sm font-semibold text-gray-900 focus:outline-none focus:ring-2 focus:ring-purple-200">
        {fund.years.map((y) => <option key={y.id} value={y.id}>{y.label}</option>)}
      </select>
      {fund.year && <StatusPill tone={YEAR_TONE[fund.year.status]}>{yearStatusText(fund.year.status)}</StatusPill>}
    </div>
  );
}

/** The lock card for "you may not open this", with the way out when a new password is all that is missing. */
export function FinanceLocked({ title, message }: { title: string; message: string }) {
  const passwordNeeded = message.toLowerCase().includes('change your password');
  return (
    <div className={`${card} mx-auto mt-6 max-w-lg p-8 text-center`}>
      <span className="mx-auto flex h-12 w-12 items-center justify-center rounded-full bg-amber-50 text-amber-700 ring-1 ring-inset ring-amber-200">
        <LockIcon className="h-6 w-6" />
      </span>
      <h1 className="mt-4 text-lg font-semibold text-gray-900">{title}</h1>
      <p className="mt-2 text-sm text-gray-700">{message}</p>
      {passwordNeeded && (
        <>
          <p className="mt-2 text-sm text-gray-500">
            These screens show the fund's figures, so they open only after you have set a password of your own.
          </p>
          <Link to="/profile" className={`${btn.primary} mt-5`}>Change my password</Link>
        </>
      )}
    </div>
  );
}

/**
 * The frame every expense screen of a fund sits in: the header with the Income | Expenses switch
 * and the year picker, the tabs, and the messages for "you may not open this".
 */
export default function ExpenseShell({ fund, title, subtitle, children }: {
  fund: Fund; title: string; subtitle?: string; children: ReactNode;
}) {
  const d = fund.department;
  const counts = useExpenseCounts(fund.code, !!d);
  const short = fundShortName(fund.code);
  const base = fundBase(fund.code);
  const q = fund.year ? `?year=${fund.year.id}` : '';
  const tab = ({ isActive }: { isActive: boolean }) =>
    `-mb-px inline-flex min-h-[44px] items-center whitespace-nowrap border-b-2 px-1 text-sm font-medium transition-colors focus-visible:outline focus-visible:outline-2 focus-visible:outline-purple-600 ${
      isActive ? 'border-purple-700 text-purple-800' : 'border-transparent text-gray-500 hover:border-gray-300 hover:text-gray-800'}`;

  if (fund.isLoading) {
    return (
      <div className="mx-auto max-w-6xl animate-pulse space-y-4" aria-busy="true" aria-label="Loading">
        <div className="h-8 w-56 rounded-lg bg-gray-200" />
        <div className="h-10 rounded-lg bg-gray-200" />
        <div className="h-40 rounded-2xl bg-gray-200" />
      </div>
    );
  }
  if (fund.error) return <FinanceLocked title={`${short} Finance`} message={errMsg(fund.error)} />;
  if (!d) return <FinanceLocked title={`${short} Finance`} message="You do not have access to this." />;

  const hasOpenYear = fund.years.some((y) => y.status === 'OPEN');

  return (
    <div className="mx-auto max-w-6xl">
      <header className="mb-5 flex flex-wrap items-end justify-between gap-4">
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-x-2 text-xs font-semibold uppercase tracking-wider text-purple-700">
            {short} Finance <span className="text-gray-300" aria-hidden="true">/</span> Faiz ul Mawaid il Burhaniyah
          </div>
          <h1 className="mt-1 text-2xl font-bold tracking-tight text-gray-900">{title}</h1>
          {subtitle && <p className="mt-1 text-sm text-gray-500">{subtitle}</p>}
        </div>
        <div className="flex flex-wrap items-center gap-3">
          <FundSwitch fund={fund} current="expenses" />
          <YearPicker fund={fund} />
        </div>
      </header>

      <nav className="mb-6 flex gap-6 overflow-x-auto border-b border-gray-200" aria-label={`${short} expenses sections`}>
        <NavLink to={`${base}/expenses${q}`} end className={tab}>
          To review
          <CountBadge count={counts?.toReview ?? 0} label={`${counts?.toReview ?? 0} receipts to review`} />
        </NavLink>
        <NavLink to={`${base}/expenses/pay${q}`} className={tab}>
          To pay
          <CountBadge count={counts?.toPay ?? 0} label={`${counts?.toPay ?? 0} people to pay`} />
        </NavLink>
        <NavLink to={`${base}/expenses/all${q}`} className={tab}>All expenses</NavLink>
        <NavLink to={`${base}/expenses/categories${q}`} className={tab}>Expense categories</NavLink>
        {fund.code === 'NIYAZ' && d.canManage && <NavLink to={`${base}/years${q}`} className={tab}>Years</NavLink>}
      </nav>

      {!hasOpenYear && (
        <div className="mb-5">
          <Notice tone="warn" title={`No ${short} year is open`}>
            Receipts can be looked at, but approving one needs an open year.{' '}
            {d.canManage
              ? <Link to={`${base}/years`} className={btn.quiet}>Set up a year</Link>
              : 'Ask the Super Admin to open one.'}
          </Notice>
        </div>
      )}

      {children}

      <p className="mt-6 flex items-center gap-1.5 text-xs text-gray-400">
        <LockIcon className="h-3.5 w-3.5" />
        {FUND_TEXT[fund.code].seenBy}
      </p>
    </div>
  );
}

/** A tab whose screen comes next. Keeps the menu and tabs complete until then. */
export function ExpensePlaceholder({ title }: { title: string }) {
  const code = useRouteFund();
  const fund = useFund(code ?? 'FMB');
  if (!code) return <FinanceLocked title="Finance" message="Page not found." />;
  return (
    <ExpenseShell fund={fund} title={title}>
      <div className={`${card} px-6 py-14 text-center`}>
        <p className="font-semibold text-gray-900">This screen is being built.</p>
        <p className="mt-1 text-sm text-gray-500">Use To review in the meantime.</p>
      </div>
    </ExpenseShell>
  );
}

export const ExpenseToPay = () => <ExpensePlaceholder title="To pay" />;
export const ExpenseAll = () => <ExpensePlaceholder title="All expenses" />;
export const ExpenseCategories = () => <ExpensePlaceholder title="Expense categories" />;
