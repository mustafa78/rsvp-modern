import { useQuery } from '@tanstack/react-query';
import { useSearchParams } from 'react-router-dom';
import { api } from '../api/client';

export type FinanceDepartment = {
  code: string;
  name: string;
  canPledge: boolean;
  canCollect: boolean;
  canManage: boolean;
  /** The fund keeps income (takhmeen and the like). Niyaz does not. */
  hasIncome: boolean;
  canSeeIncome: boolean;
  /** Where a copy of each payment record is emailed; null when nowhere. */
  recordsEmail: string | null;
  /** The site can send email at all. */
  emailOn: boolean;
  canReviewExpenses: boolean;
  canChargeExpenses: boolean;
  canSetupExpenses: boolean;
};

export type FinanceYear = {
  id: number;
  label: string;
  startsOn: string;
  endsOn: string;
  firstUnitRate: number;
  multiUnitRate: number;
  status: 'DRAFT' | 'OPEN' | 'CLOSED';
};

export type Pledge = {
  units: number | null;
  calculatedAmount: number | null;
  amount: number;
  overrideReason: string | null;
  note: string | null;
  pledgedOn: string;
  imported: boolean;
};

export type FamilyRow = {
  personId: number;
  itsNumber: string;
  name: string;
  active: boolean;
  lastYearTakhmeen: Pledge | null;
  takhmeen: Pledge | null;
  zabihat: Pledge | null;
  takhmeenPaid: number;
  zabihatPaid: number;
  /** Takhmeen plus Zabihat less what has been paid. Negative is a credit. */
  balance: number;
  status: PayStatus;
  /** Post-dated checks held towards takhmeen and Zabihat. Not taken off the balance. */
  checksHeld: number;
};

/** NOT_DONE means no takhmeen has been recorded yet. */
export type PayStatus = 'NOT_DONE' | 'UNPAID' | 'PART_PAID' | 'PAID';

export const STATUS_TEXT: Record<PayStatus, string> = { NOT_DONE: 'Not done yet', UNPAID: 'Unpaid', PART_PAID: 'Part paid', PAID: 'Paid' };
export const STATUS_TONE = { NOT_DONE: 'gray', UNPAID: 'red', PART_PAID: 'amber', PAID: 'green' } as const;

export type PaymentMethod = 'CHECK' | 'ZELLE' | 'CASH';
export const METHOD_TEXT: Record<string, string> = { CHECK: 'Check', ZELLE: 'Zelle', CASH: 'Cash', NOT_RECORDED: 'Not recorded' };

export type Payment = {
  id: number;
  personId: number | null;
  payer: string | null;
  kind: 'TAKHMEEN' | 'ZABIHAT' | 'OTHER';
  contributionId: number | null;
  contributionName: string | null;
  paidOn: string;
  method: PaymentMethod | null;
  reference: string | null;
  amount: number;
  note: string | null;
  imported: boolean;
  recordedBy: string | null;
  recordedAt: string;
  voided: boolean;
  voidReason: string | null;
  voidedBy: string | null;
  /** Made when a post-dated check was deposited. It is undone from the check, not voided here. */
  fromCheck: boolean;
};

export type ContributionType = { id: number; code: string; name: string; suggestedAmount: number };

export type Contribution = {
  id: number;
  typeId: number;
  typeName: string;
  personId: number | null;
  itsNumber: string | null;
  name: string;
  forDate: string;
  amount: number;
  paid: number;
  balance: number;
  status: PayStatus;
  note: string | null;
  payments: Payment[];
};

export type FamilyAccount = {
  year: FinanceYear;
  personId: number;
  itsNumber: string;
  name: string;
  takhmeen: Pledge | null;
  zabihat: Pledge | null;
  takhmeenPaid: number;
  zabihatPaid: number;
  takhmeenBalance: number;
  zabihatBalance: number;
  status: PayStatus;
  payments: Payment[];
  contributions: Contribution[];
  checks: PostDatedCheck[];
};

export type CheckStatus = 'HELD' | 'DEPOSITED' | 'RETURNED' | 'CANCELLED';

/** A post-dated check a family has handed over. While HELD it is not money received. */
export type PostDatedCheck = {
  id: number;
  personId: number;
  itsNumber: string;
  name: string;
  kind: 'TAKHMEEN' | 'ZABIHAT' | 'OTHER';
  contributionId: number | null;
  contributionName: string | null;
  checkDate: string;
  checkNumber: string | null;
  amount: number;
  note: string | null;
  status: CheckStatus;
  depositedOn: string | null;
  closeReason: string | null;
  recordedBy: string | null;
  recordedAt: string;
};

export function checkFor(c: PostDatedCheck): string {
  if (c.kind === 'TAKHMEEN') return 'Takhmeen';
  if (c.kind === 'ZABIHAT') return 'Zabihat';
  return c.contributionName ?? 'Other';
}

const localDate = (iso: string) => {
  const [y, m, d] = iso.split('-').map(Number);
  return new Date(y, m - 1, d);
};

/** Whole days from one yyyy-mm-dd date to another. Negative when "to" is earlier. */
export function daysBetween(from: string, to: string): number {
  return Math.round((localDate(to).getTime() - localDate(from).getTime()) / 86_400_000);
}

/** The same day a number of months later. The 31st becomes the last day of a shorter month. */
export function addMonths(iso: string, months: number): string {
  const [y, m, d] = iso.split('-').map(Number);
  const first = new Date(y, m - 1 + months, 1);
  const last = new Date(first.getFullYear(), first.getMonth() + 1, 0).getDate();
  return `${first.getFullYear()}-${String(first.getMonth() + 1).padStart(2, '0')}-${String(Math.min(d, last)).padStart(2, '0')}`;
}

/**
 * How many held checks have reached their date, for the reminder badge. Asked with this device's
 * own date, and again whenever the window is looked at, so it is right first thing in the morning.
 */
export function useChecksDue(enabled = true) {
  const on = todayIso();
  const { data } = useQuery<{ count: number; amount: number }>({
    queryKey: ['finance-checks-due', on],
    queryFn: async () => (await api.get(`/finance/FMB/checks/due?on=${on}`)).data,
    enabled,
    retry: false,
    staleTime: 60_000,
    refetchOnWindowFocus: true,
  });
  return data ?? null;
}

export type Position = { pledged: number; collected: number; outstanding: number };

export type Summary = {
  year: FinanceYear;
  families: number;
  takhmeen: Position;
  zabihat: Position;
  other: Position;
  total: Position;
  statuses: { status: PayStatus; families: number }[];
  byMethod: { method: string; count: number; amount: number }[];
};

export type PaymentLine = { kind: 'TAKHMEEN' | 'ZABIHAT' | 'OTHER'; contributionId?: number; amount: number };

/** What a payment was for, in words. */
export function paymentFor(p: Payment): string {
  if (p.kind === 'TAKHMEEN') return 'Takhmeen';
  if (p.kind === 'ZABIHAT') return 'Zabihat';
  return p.contributionName ?? 'Other';
}

/** Today as yyyy-mm-dd in this device's own time zone. */
export function todayIso(): string {
  const d = new Date();
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
}

export type FamiliesResponse = {
  year: FinanceYear;
  previousYearLabel: string | null;
  totals: { families: number; done: number; takhmeenTotal: number; zabihatTotal: number; collected: number; outstanding: number; checksHeld: number };
  families: FamilyRow[];
};

/** Every role that opens a finance screen of its own. The Super Admin opens them all as well. */
export const FINANCE_ROLES = ['FMB_TAKHMEEN', 'FMB_TREASURER', 'FMB_SECRETARY', 'NIYAZ_TREASURER', 'NIYAZ_SECRETARY'];

/** Roles that see FMB income (takhmeen). Janab and the FMB treasurer. */
const FMB_INCOME_ROLES = ['FMB_TAKHMEEN', 'FMB_TREASURER'];

/**
 * Where a person who holds only finance roles starts: FMB income when they can see it, then FMB
 * expenses, then Niyaz expenses.
 */
export function financeHome(roles: string[]): string {
  if (roles.some((r) => FMB_INCOME_ROLES.includes(r))) return '/admin/finance/fmb';
  if (roles.includes('FMB_SECRETARY')) return '/admin/finance/fmb/expenses';
  return '/admin/finance/niyaz/expenses';
}

/** True when every role but USER is a finance role, so there is nothing else in the admin area. */
export function isFinanceOnly(roles: string[]): boolean {
  return roles.some((r) => FINANCE_ROLES.includes(r)) && roles.every((r) => r === 'USER' || FINANCE_ROLES.includes(r));
}

export type FundCode = 'FMB' | 'NIYAZ';

/** A fund's expenses waiting: receipts to review and people to pay. */
export function useExpenseCounts(code: string, enabled = true) {
  const { data } = useQuery<{ toReview: number; toPay: number }>({
    queryKey: ['finance-expense-counts', code],
    queryFn: async () => (await api.get(`/finance/${code}/expenses/counts`)).data,
    enabled,
    retry: false,
    staleTime: 60_000,
    refetchOnWindowFocus: true,
  });
  return data ?? null;
}

export function money(value: number | null | undefined): string {
  if (value === null || value === undefined) return '–';
  return value.toLocaleString('en-US', { style: 'currency', currency: 'USD', minimumFractionDigits: 0, maximumFractionDigits: 2 });
}

/** Whole numbers show without decimals: 3, not 3.00. */
export function unitsText(units: number | null | undefined): string {
  if (units === null || units === undefined) return 'Custom';
  return Number.isInteger(units) ? String(units) : String(units);
}

/**
 * The unit rule, the same as on the server: one unit is the first-unit rate, two or more are the
 * multi-unit rate each. Returns null when the rule does not apply (no units or a fraction).
 */
export function ruleAmount(year: FinanceYear, units: number | null): number | null {
  if (units === null || !Number.isInteger(units) || units < 1) return null;
  return units === 1 ? year.firstUnitRate : units * year.multiUnitRate;
}

export function ruleText(year: FinanceYear): string {
  return `1 unit = ${money(year.firstUnitRate)} · 2 or more = units × ${money(year.multiUnitRate)}`;
}

/** The FMB department as this user may use it, its years, and the year picked in the address bar. */
export const useFmb = () => useFund('FMB');

/** A fund as this user may use it, its years, and the year picked in the address bar. */
export function useFund(code: FundCode) {
  const [params, setParams] = useSearchParams();
  const departments = useQuery<FinanceDepartment[]>({
    queryKey: ['finance-departments'],
    queryFn: async () => (await api.get('/finance/departments')).data,
    retry: false,
  });
  const years = useQuery<FinanceYear[]>({
    queryKey: ['finance-years', code],
    queryFn: async () => (await api.get(`/finance/${code}/years`)).data,
    retry: false,
  });
  const wanted = Number(params.get('year'));
  const year =
    years.data?.find((y) => y.id === wanted) ??
    years.data?.find((y) => y.status === 'OPEN') ??
    years.data?.[0] ??
    null;
  const setYear = (id: number) => {
    const next = new URLSearchParams(params);
    next.set('year', String(id));
    setParams(next, { replace: true });
  };
  return {
    code,
    department: departments.data?.find((d) => d.code === code) ?? null,
    years: years.data ?? [],
    year,
    setYear,
    isLoading: departments.isLoading || years.isLoading,
    error: departments.error ?? years.error,
  };
}
