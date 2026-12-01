import { useQuery } from '@tanstack/react-query';
import { useSearchParams } from 'react-router-dom';
import { api } from '../api/client';

export type FinanceDepartment = { code: string; name: string; canPledge: boolean; canCollect: boolean; canManage: boolean };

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
};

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
  totals: { families: number; done: number; takhmeenTotal: number; zabihatTotal: number; collected: number; outstanding: number };
  families: FamilyRow[];
};

export const FINANCE_ROLES = ['FMB_TAKHMEEN', 'FMB_TREASURER'];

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
export function useFmb() {
  const [params, setParams] = useSearchParams();
  const departments = useQuery<FinanceDepartment[]>({
    queryKey: ['finance-departments'],
    queryFn: async () => (await api.get('/finance/departments')).data,
    retry: false,
  });
  const years = useQuery<FinanceYear[]>({
    queryKey: ['finance-years', 'FMB'],
    queryFn: async () => (await api.get('/finance/FMB/years')).data,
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
    department: departments.data?.find((d) => d.code === 'FMB') ?? null,
    years: years.data ?? [],
    year,
    setYear,
    isLoading: departments.isLoading || years.isLoading,
    error: departments.error ?? years.error,
  };
}
