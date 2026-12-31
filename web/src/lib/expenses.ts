import { useQuery } from '@tanstack/react-query';
import { API_BASE, api } from '../api/client';

// Shoppers' receipts: the shapes the /api/expenses endpoints send, and the small helpers the
// receipt screens share. Money typed by a person is kept as text and added up in whole cents.

export type LineStatus = 'WAITING' | 'APPROVED' | 'SENT_BACK' | 'PAID' | 'SETTLED' | 'DECLINED';

export const LINE_TEXT: Record<LineStatus, string> = {
  WAITING: 'Waiting',
  APPROVED: 'Approved',
  SENT_BACK: 'Sent back',
  PAID: 'Paid',
  SETTLED: 'Approved, nothing to repay',
  DECLINED: 'Not approved',
};

export const LINE_TONE: Record<LineStatus, 'amber' | 'green' | 'red' | 'gray'> = {
  WAITING: 'amber',
  APPROVED: 'green',
  SENT_BACK: 'red',
  PAID: 'gray',
  SETTLED: 'gray',
  DECLINED: 'red',
};

/** One part of a receipt being filled in. `amount` is what was typed, for example "12.30". */
export type Part = { fundCode: string | null; eventId: number | null; categoryId: number | null; description: string; amount: string };

export const emptyPart = (): Part => ({ fundCode: null, eventId: null, categoryId: null, description: '', amount: '' });

/** `paidOn`: the payout's date once the line is PAID. */
export type Line = {
  id: number;
  fundCode: string | null;
  fundName: string | null;
  eventId: number | null;
  eventLabel: string | null;
  eventCancelled: boolean;
  categoryId: number | null;
  categoryName: string | null;
  description: string | null;
  amount: number;
  status: LineStatus;
  sentBackReason: string | null;
  paidOn: string | null;
  /** Why a part was not approved. */
  declinedReason: string | null;
  /** The payment that paid this part, once paid. */
  payoutId: number | null;
};

/** One part as the shopper claimed it, before a treasurer changed the split. */
export type ClaimLine = {
  fundCode: string | null; fundName: string | null; forLabel: string | null; categoryName: string | null;
  description: string | null; amount: number;
};

export type ReceiptFile = { id: number; contentType: string; sizeBytes: number };

/** `locked`: a line is approved, settled or paid, so only sent-back parts may change. */
export type Receipt = {
  id: number;
  shopperId: number;
  shopperName: string | null;
  storeName: string;
  purchasedOn: string;
  total: number;
  note: string | null;
  noRepayment: boolean;
  fundPaid: boolean;
  locked: boolean;
  lines: Line[];
  files: ReceiptFile[];
  createdAt: string;
  /** Why there is no photo or PDF, when there is none. */
  noFileReason: string | null;
  /** The parts as the shopper claimed them, when a treasurer has since changed the split; else null. */
  shopperClaim: ClaimLine[] | null;
};

/** `open`: receipts with a part not yet paid or settled. `waiting`/`approved`: owed to the shopper. */
export type Mine = { waiting: number; approved: number; open: Receipt[]; done: Receipt[] };

/** `system`: the application relies on it. `other`: the one that needs a description. */
export type ExpenseCategory = { id: number; name: string; active: boolean; system: boolean; other: boolean; uses: number };
export type StoreOption = { id: number; name: string };
/** `categories`: most used first. */
export type FundOption = { code: string; name: string; categories: ExpenseCategory[] };
export type EventOption = { id: number; type: 'THAALI' | 'NIYAZ'; label: string; date: string; cancelled: boolean; fundCode: string };
export type ExpenseOptions = { stores: StoreOption[]; funds: FundOption[]; events: EventOption[] };

/** What a fund's own expense forms offer its treasurer: only this fund's categories and kind of event. */
export type FundOptions = { stores: StoreOption[]; categories: ExpenseCategory[]; events: EventOption[] };

/** One expense line as the fund's lists show it. `paidOn`: the payout's date once PAID. */
export type ExpenseRow = {
  lineId: number;
  receiptId: number | null;
  shopperName: string | null;
  storeName: string | null;
  expenseDate: string;
  eventLabel: string | null;
  categoryName: string | null;
  description: string | null;
  amount: number;
  status: LineStatus;
  yearLabel: string | null;
  paidOn: string | null;
  noRepayment: boolean;
  fundPaid: boolean;
};

/** Everything one person is owed by the fund. `oldest`: the earliest expense date among the lines. */
export type Payee = { personId: number; name: string | null; total: number; receiptCount: number; oldest: string | null; lines: ExpenseRow[] };

export type Payout = {
  id: number; payeeName: string | null; paidOn: string; method: string; reference: string | null;
  amount: number; voided: boolean; voidReason: string | null;
  /** When the payment record was last emailed; null when it has not been. */
  recordEmailedAt: string | null;
};

export type TeamFilters = { status?: LineStatus | ''; shopperId?: number | null };

export function useExpenseOptions(older = false, enabled = true) {
  return useQuery<ExpenseOptions>({
    queryKey: ['expenses-options', older],
    queryFn: async () => (await api.get(`/expenses/options${older ? '?older=true' : ''}`)).data,
    enabled,
    retry: false,
    staleTime: 60_000,
  });
}

/** Stores, this fund's categories and this fund's recent events, from the finance endpoint. */
export function useFundOptions(code: string, older = false, enabled = true) {
  return useQuery<FundOptions>({
    queryKey: ['finance-expense-options', code, older],
    queryFn: async () => (await api.get(`/finance/${code}/expenses/options${older ? '?older=true' : ''}`)).data,
    enabled,
    retry: false,
    staleTime: 60_000,
  });
}

export function useMine(enabled = true) {
  return useQuery<Mine>({
    queryKey: ['expenses-mine'],
    queryFn: async () => (await api.get('/expenses/mine')).data,
    enabled,
    retry: false,
  });
}

export function useTeam(filters: TeamFilters, enabled = true) {
  const q = new URLSearchParams();
  if (filters.status) q.set('status', filters.status);
  if (filters.shopperId) q.set('shopperId', String(filters.shopperId));
  const qs = q.toString();
  return useQuery<Receipt[]>({
    queryKey: ['expenses-team', filters.status ?? '', filters.shopperId ?? null],
    queryFn: async () => (await api.get(`/expenses/team${qs ? `?${qs}` : ''}`)).data,
    enabled,
    retry: false,
  });
}

/** The signed-in person's roles, from the same cache the header uses. */
export function useMyRoles(): { roles: string[]; isLoading: boolean } {
  const { data, isLoading } = useQuery<{ roles: string[] }>({
    queryKey: ['me'],
    queryFn: () => api.me() as Promise<{ roles: string[] }>,
    retry: false,
    staleTime: 1000 * 60 * 5,
  });
  return { roles: data?.roles ?? [], isLoading };
}

export const isShopper = (roles: string[]) => roles.includes('SHOPPER') || roles.includes('SUPER_ADMIN');
export const isShopLead = (roles: string[]) => roles.includes('SHOPPING_COORDINATOR') || roles.includes('SUPER_ADMIN');

/** "12.30" as 1230. Null when it is not an amount of money (empty, negative, or more than two decimals). */
export function toCents(text: string): number | null {
  const t = text.trim().replace(/^\$/, '').replace(/,/g, '');
  if (!/^\d+(\.\d{0,2})?$/.test(t) && !/^\.\d{1,2}$/.test(t)) return null;
  const [whole, frac = ''] = t.split('.');
  return Number(whole || '0') * 100 + Number((frac + '00').slice(0, 2));
}

const DOLLARS = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD', minimumFractionDigits: 2, maximumFractionDigits: 2 });

/**
 * An amount on the expense screens, always with cents and thousands separators: $142.50, $5.00,
 * $1,234.00. "–" when there is none. (The takhmeen screens keep finance.ts's money().)
 */
export function dollars(value: number | null | undefined): string {
  if (value === null || value === undefined) return '–';
  return DOLLARS.format(value);
}

/** Cents as the number the server reads, with at most two decimals. */
export const centsToAmount = (cents: number): number => Number((cents / 100).toFixed(2));

/** Cents as text for an input: 1230 as "12.30". */
export const centsText = (cents: number): string => (cents / 100).toFixed(2);

/** The parts added up, in cents, to avoid float drift. A part with no valid amount counts as nothing. */
export function partsTotal(parts: Part[]): number {
  return parts.reduce((sum, p) => sum + (toCents(p.amount) ?? 0), 0);
}

/** What a line or part was for: the event, or "Niyaz, general" when it is for the fund as a whole. */
export function fundShort(code: string | null, name?: string | null): string {
  if (code === 'FMB') return 'FMB';
  if (code === 'NIYAZ') return 'Niyaz';
  return name ?? code ?? 'Fund';
}

export function lineFor(l: Line): string {
  return l.eventLabel ?? `${fundShort(l.fundCode, l.fundName)}, general`;
}

/** The multipart body: "data" as a JSON blob, "files" once per file. */
export function receiptForm(data: object, files: File[]): FormData {
  const fd = new FormData();
  fd.append('data', new Blob([JSON.stringify(data)], { type: 'application/json' }));
  files.forEach((f) => fd.append('files', f, f.name));
  return fd;
}

/** Sends a multipart form. The browser sets the Content-Type with its boundary. Errors carry the server's text. */
export async function sendForm<T>(method: 'POST' | 'PUT', path: string, body: FormData): Promise<T> {
  const res = await fetch(`${API_BASE}/api${path}`, { method, body, credentials: 'include' });
  if (!res.ok) {
    const txt = await res.text();
    throw new Error(txt || res.statusText);
  }
  return res.headers.get('content-type')?.includes('application/json') ? await res.json() : (undefined as T);
}

/** Where a stored receipt file is opened. */
export const fileUrl = (id: number) => `${API_BASE}/api/expenses/files/${id}`;

/** The PDF record of a payment, from a fund's screens. */
export const recordUrl = (fundCode: string, payoutId: number) =>
  `${API_BASE}/api/finance/${fundCode}/expenses/payouts/${payoutId}/record`;
/** The PDF record of a payment made to the person signed in. */
export const myRecordUrl = (payoutId: number) => `${API_BASE}/api/expenses/payouts/${payoutId}/record`;

/** The server's answer when a receipt changed while the treasurer was looking at it. */
export const RECEIPT_CHANGED = 'This receipt changed. Review it again.';

/** The server's limit per file. A file still over it after shrinking is refused before upload. */
export const MAX_FILE_BYTES = 5 * 1024 * 1024;
export const FILE_TOO_LARGE = 'That file is larger than 5 MB.';

const SHRINK_ABOVE = 400 * 1024;
const LONGEST_SIDE = 1600;

/**
 * A phone photo made small enough to upload quickly: longest side 1600 px, JPEG quality 0.8.
 * PDFs and files under 400 KB are returned as they are, and so is any photo the browser cannot
 * read or that would not get smaller.
 */
export async function shrinkImage(file: File): Promise<File> {
  if (file.type === 'application/pdf' || !file.type.startsWith('image/') || file.size < SHRINK_ABOVE) return file;
  try {
    const bitmap = await loadImage(file);
    const scale = Math.min(1, LONGEST_SIDE / Math.max(bitmap.width, bitmap.height));
    const w = Math.max(1, Math.round(bitmap.width * scale));
    const h = Math.max(1, Math.round(bitmap.height * scale));
    const canvas = document.createElement('canvas');
    canvas.width = w;
    canvas.height = h;
    const ctx = canvas.getContext('2d');
    if (!ctx) return file;
    ctx.drawImage(bitmap, 0, 0, w, h);
    const blob = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/jpeg', 0.8));
    if (!blob || blob.size >= file.size) return file;
    const name = file.name.replace(/\.[^.]*$/, '') + '.jpg';
    return new File([blob], name, { type: 'image/jpeg', lastModified: Date.now() });
  } catch {
    return file;
  }
}

async function loadImage(file: File): Promise<CanvasImageSource & { width: number; height: number }> {
  if (typeof createImageBitmap === 'function') {
    try {
      return await createImageBitmap(file, { imageOrientation: 'from-image' } as ImageBitmapOptions);
    } catch {
      // Fall through to an <img>, which some browsers decode when createImageBitmap does not.
    }
  }
  const url = URL.createObjectURL(file);
  try {
    const img = new Image();
    img.src = url;
    await img.decode();
    return Object.assign(img, { width: img.naturalWidth, height: img.naturalHeight });
  } finally {
    URL.revokeObjectURL(url);
  }
}
