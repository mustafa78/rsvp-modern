import { ReactNode, useEffect, useRef, useState } from 'react';
import { useLocation } from 'react-router-dom';

// The shared look of the finance screens: one card, one set of buttons, one status pill, one table
// style. Kept here so the four screens stay consistent with each other.

export const card = 'rounded-2xl border border-gray-200 bg-white shadow-sm';

const focus = 'focus-visible:outline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-purple-600';
const btnBase = `inline-flex items-center justify-center gap-2 rounded-lg px-4 py-2 text-sm font-semibold transition-colors disabled:cursor-not-allowed disabled:opacity-50 ${focus}`;

export const btn = {
  primary: `${btnBase} bg-purple-700 text-white shadow-sm hover:bg-purple-800`,
  secondary: `${btnBase} border border-gray-300 bg-white text-gray-700 shadow-sm hover:bg-gray-50`,
  danger: `${btnBase} bg-red-600 text-white shadow-sm hover:bg-red-700`,
  quiet: `rounded text-sm font-medium text-purple-700 hover:text-purple-900 hover:underline disabled:text-gray-400 disabled:no-underline ${focus}`,
};

/** Inputs on these screens. Written out in full (not the app's .input) so an icon or a $ can sit inside the left edge. */
export const field = 'h-11 w-full rounded-xl border border-gray-300 bg-white px-3 text-base text-gray-900 placeholder:text-gray-400 focus:border-purple-500 focus:outline-none focus:ring-2 focus:ring-purple-100';
export const label = 'block text-sm font-medium text-gray-700';

export const table = {
  wrap: `${card} overflow-hidden`,
  head: 'border-b border-gray-200 bg-gray-50/80 text-left text-[11px] font-semibold uppercase tracking-wider text-gray-500',
  th: 'whitespace-nowrap px-4 py-3',
  body: 'divide-y divide-gray-100',
  row: 'transition-colors hover:bg-purple-50/40',
  td: 'px-4 py-3',
  empty: 'px-4 py-12 text-center text-sm text-gray-500',
};

type Tone = 'green' | 'amber' | 'gray' | 'red' | 'purple';

const PILL: Record<Tone, string> = {
  green: 'bg-emerald-50 text-emerald-800 ring-emerald-600/20',
  amber: 'bg-amber-50 text-amber-800 ring-amber-600/20',
  gray: 'bg-gray-50 text-gray-600 ring-gray-500/20',
  red: 'bg-red-50 text-red-700 ring-red-600/20',
  purple: 'bg-purple-50 text-purple-800 ring-purple-600/20',
};
const DOT: Record<Tone, string> = {
  green: 'bg-emerald-500', amber: 'bg-amber-500', gray: 'bg-gray-400', red: 'bg-red-500', purple: 'bg-purple-500',
};

export function StatusPill({ tone, children }: { tone: Tone; children: ReactNode }) {
  return (
    <span className={`inline-flex items-center gap-1.5 whitespace-nowrap rounded-full px-2.5 py-0.5 text-xs font-medium ring-1 ring-inset ${PILL[tone]}`}>
      <span className={`h-1.5 w-1.5 rounded-full ${DOT[tone]}`} aria-hidden="true" />
      {children}
    </span>
  );
}

export const YEAR_TONE = { OPEN: 'green', DRAFT: 'amber', CLOSED: 'gray' } as const;
export const yearStatusText = (s: 'OPEN' | 'DRAFT' | 'CLOSED') => s.charAt(0) + s.slice(1).toLowerCase();

const NOTICE: Record<'info' | 'warn' | 'error' | 'success', { box: string; icon: ReactNode }> = {
  info: { box: 'border-gray-200 bg-white text-gray-700', icon: <path d="M12 8h.01M11 12h1v4h1M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0Z" /> },
  warn: { box: 'border-amber-200 bg-amber-50 text-amber-900', icon: <path d="M12 9v4m0 4h.01M10.3 3.9 2.6 17.2A2 2 0 0 0 4.3 20h15.4a2 2 0 0 0 1.7-2.8L13.7 3.9a2 2 0 0 0-3.4 0Z" /> },
  error: { box: 'border-red-200 bg-red-50 text-red-800', icon: <path d="M12 8v5m0 3h.01M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0Z" /> },
  success: { box: 'border-emerald-200 bg-emerald-50 text-emerald-900', icon: <path d="m8.5 12.5 2.5 2.5 4.5-5M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0Z" /> },
};

/** A message strip with an icon. Errors are announced to screen readers. */
export function Notice({ tone = 'info', title, children }: { tone?: keyof typeof NOTICE; title?: string; children?: ReactNode }) {
  return (
    <div className={`flex gap-3 rounded-xl border px-4 py-3 text-sm ${NOTICE[tone].box}`} role={tone === 'error' ? 'alert' : 'status'}>
      <Svg className="mt-0.5 h-5 w-5 flex-shrink-0">{NOTICE[tone].icon}</Svg>
      <div className="min-w-0">
        {title && <div className="font-semibold">{title}</div>}
        {children && <div className={title ? 'mt-0.5' : ''}>{children}</div>}
      </div>
    </div>
  );
}

/** A family's initials in a soft circle, so rows are easier to tell apart at a glance. */
/** A small count on a tab or menu item, for things waiting to be done. */
/**
 * A row of tabs that scrolls sideways when it does not fit. A fade at an edge says there are more
 * tabs that way, and the current tab is brought into view when the page opens.
 */
export function TabStrip({ label: ariaLabel, children }: { label: string; children: ReactNode }) {
  const ref = useRef<HTMLElement>(null);
  const [more, setMore] = useState({ left: false, right: false });
  const { pathname } = useLocation();
  const measure = () => {
    const el = ref.current;
    if (!el) return;
    const left = el.scrollLeft > 1;
    const right = el.scrollLeft + el.clientWidth < el.scrollWidth - 1;
    setMore((cur) => (cur.left === left && cur.right === right ? cur : { left, right }));
  };
  // On arriving at a page, centre its tab. Not on every render, or it would fight the person's own scrolling.
  useEffect(() => {
    const el = ref.current;
    const current = el?.querySelector<HTMLElement>('[aria-current="page"]');
    if (el && current) el.scrollLeft = Math.max(0, current.offsetLeft - (el.clientWidth - current.offsetWidth) / 2);
    measure();
  }, [pathname]);
  useEffect(() => {
    const el = ref.current;
    if (!el) return;
    el.addEventListener('scroll', measure, { passive: true });
    // Also when the strip or its tabs change size: the window, or a count badge arriving.
    const watch = new ResizeObserver(measure);
    watch.observe(el);
    Array.from(el.children).forEach((c) => watch.observe(c));
    return () => { el.removeEventListener('scroll', measure); watch.disconnect(); };
  }, []);
  const fade = 'pointer-events-none absolute bottom-px top-0 w-10 from-gray-50 to-transparent';
  return (
    <div className="relative mb-6">
      <nav ref={ref} className="flex gap-6 overflow-x-auto border-b border-gray-200" aria-label={ariaLabel}>{children}</nav>
      {more.left && <span aria-hidden="true" className={`${fade} left-0 bg-gradient-to-r`} />}
      {more.right && <span aria-hidden="true" className={`${fade} right-0 bg-gradient-to-l`} />}
    </div>
  );
}

export function CountBadge({ count, label: text }: { count: number; label: string }) {
  if (count <= 0) return null;
  return (
    <span className="ml-1.5 inline-flex min-w-[1.25rem] items-center justify-center rounded-full bg-amber-500 px-1.5 text-[11px] font-semibold leading-5 tabular-nums text-white" aria-label={text}>
      {count > 99 ? '99+' : count}
    </span>
  );
}

export function Avatar({ name, size = 'md' }: { name: string; size?: 'md' | 'lg' }) {
  const words = name.replace(/[^\p{L}\s]/gu, ' ').trim().split(/\s+/).filter(Boolean);
  const initials = ((words[0]?.[0] ?? '') + (words.length > 1 ? words[words.length - 1][0] : '')).toUpperCase();
  return (
    <span aria-hidden="true"
      className={`inline-flex flex-shrink-0 items-center justify-center rounded-full bg-purple-50 font-semibold text-purple-700 ring-1 ring-inset ring-purple-100 ${size === 'lg' ? 'h-12 w-12 text-base' : 'h-9 w-9 text-xs'}`}>
      {initials || '–'}
    </span>
  );
}

export function ProgressBar({ done, total, className = '', label: text }: { done: number; total: number; className?: string; label?: string }) {
  const pct = total > 0 ? Math.min(100, Math.round((100 * done) / total)) : 0;
  return (
    <div className={`h-1.5 overflow-hidden rounded-full bg-gray-100 ${className}`} role="progressbar" aria-valuemin={0} aria-valuemax={total} aria-valuenow={done}
      aria-label={text ?? `${done} of ${total} families done`}>
      <div className="h-full rounded-full bg-emerald-500 transition-[width] duration-300" style={{ width: `${pct}%` }} />
    </div>
  );
}

/** A choice of a few options shown side by side, with an optional count on each. */
export function Segmented<T extends string>({ value, onChange, options, label: ariaLabel }: {
  value: T; onChange: (v: T) => void; options: { value: T; label: string; count?: number }[]; label: string;
}) {
  return (
    <div className="inline-flex rounded-lg bg-gray-100 p-1" role="group" aria-label={ariaLabel}>
      {options.map((o) => {
        const active = o.value === value;
        return (
          <button key={o.value} type="button" aria-pressed={active} onClick={() => onChange(o.value)}
            className={`inline-flex items-center gap-1.5 rounded-md px-3 py-1.5 text-sm font-medium transition-colors ${focus} ${active ? 'bg-white text-gray-900 shadow-sm' : 'text-gray-600 hover:text-gray-900'}`}>
            {o.label}
            {o.count !== undefined && (
              <span className={`rounded-full px-1.5 text-xs tabular-nums ${active ? 'bg-purple-100 text-purple-800' : 'bg-gray-200 text-gray-600'}`}>{o.count}</span>
            )}
          </button>
        );
      })}
    </div>
  );
}

/**
 * Asks once before something that is hard to undo. Escape or Cancel closes it; the server's refusal,
 * when there is one, is shown inside it.
 */
export function ConfirmDialog({ title, children, confirmText, tone = 'primary', busy, error, onConfirm, onCancel }: {
  title: string; children?: ReactNode; confirmText: string; tone?: 'primary' | 'danger'; busy: boolean;
  error?: string | null; onConfirm: () => void; onCancel: () => void;
}) {
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape' && !busy) onCancel(); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [busy, onCancel]);
  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-gray-900/50 p-4 backdrop-blur-sm" role="dialog" aria-modal="true" aria-labelledby="confirm-title">
      <div className="w-full max-w-md rounded-2xl bg-white p-6 shadow-xl">
        <h2 id="confirm-title" className="text-lg font-semibold text-gray-900">{title}</h2>
        {children && <div className="mt-2 text-sm text-gray-600">{children}</div>}
        {error && <div className="mt-3"><Notice tone="error">{error}</Notice></div>}
        <div className="mt-6 flex flex-wrap justify-end gap-2">
          <button type="button" onClick={onCancel} disabled={busy} className={`${btn.secondary} min-h-[44px]`}>Cancel</button>
          <button type="button" onClick={onConfirm} disabled={busy} autoFocus className={`${tone === 'danger' ? btn.danger : btn.primary} min-h-[44px]`}>
            {busy ? 'Saving…' : confirmText}
          </button>
        </div>
      </div>
    </div>
  );
}

/** "2026-03-21" as "Mar 21, 2026", read as a local date so it never slips a day. */
export function dateText(iso: string): string {
  const [y, m, d] = iso.split('-').map(Number);
  if (!y || !m || !d) return iso;
  return new Date(y, m - 1, d).toLocaleDateString('en-US', { month: 'short', day: 'numeric', year: 'numeric' });
}

function Svg({ children, className = 'h-4 w-4' }: { children: ReactNode; className?: string }) {
  return (
    <svg className={className} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      {children}
    </svg>
  );
}

type IconProps = { className?: string };
export const SearchIcon = (p: IconProps) => <Svg {...p}><circle cx="11" cy="11" r="7" /><path d="m20 20-3.5-3.5" /></Svg>;
export const DownloadIcon = (p: IconProps) => <Svg {...p}><path d="M12 4v11m0 0-4-4m4 4 4-4M5 20h14" /></Svg>;
export const UploadIcon = (p: IconProps) => <Svg {...p}><path d="M12 16V5m0 0-4 4m4-4 4 4M5 20h14" /></Svg>;
export const PlusIcon = (p: IconProps) => <Svg {...p}><path d="M12 5v14M5 12h14" /></Svg>;
export const MinusIcon = (p: IconProps) => <Svg {...p}><path d="M5 12h14" /></Svg>;
export const CheckIcon = (p: IconProps) => <Svg {...p}><path d="m5 12.5 4.5 4.5L19 7.5" /></Svg>;
export const ArrowRightIcon = (p: IconProps) => <Svg {...p}><path d="M5 12h14m0 0-5-5m5 5-5 5" /></Svg>;
export const LockIcon = (p: IconProps) => <Svg {...p}><rect x="5" y="11" width="14" height="9" rx="2" /><path d="M8 11V8a4 4 0 0 1 8 0v3" /></Svg>;
export const BankIcon = (p: IconProps) => <Svg {...p}><path d="M4 10h16M5 10v8m4.7-8v8m4.6-8v8M19 10v8M3 20h18M12 4l8 4H4l8-4Z" /></Svg>;
export const ClockIcon = (p: IconProps) => <Svg {...p}><circle cx="12" cy="12" r="8.5" /><path d="M12 7.5V12l3 2" /></Svg>;
export const CalendarIcon = (p: IconProps) => <Svg {...p}><rect x="4" y="5" width="16" height="15" rx="2" /><path d="M8 3v4m8-4v4M4 10h16" /></Svg>;
