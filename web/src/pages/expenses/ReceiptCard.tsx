import { ReactNode, useState } from 'react';
import { Link } from 'react-router-dom';
import { LINE_TEXT, LINE_TONE, Receipt, fileUrl, lineFor, dollars } from '../../lib/expenses';
import { Avatar, LockIcon, StatusPill, btn, card, dateText } from '../admin/finance/ui';

/**
 * One receipt as a card: store, total, date and its parts, each with its status. The shopper's own
 * cards carry the actions (fix, change, withdraw); the lead's team view shows the shopper instead.
 */
export default function ReceiptCard({ receipt: r, showShopper = false, onWithdraw, withdrawing = false }: {
  receipt: Receipt;
  showShopper?: boolean;
  /** Given on the shopper's own cards. Offered only while nothing on the receipt is approved. */
  onWithdraw?: () => void;
  withdrawing?: boolean;
}) {
  const [confirming, setConfirming] = useState(false);
  const own = !!onWithdraw;
  const sentBack = r.lines.filter((l) => l.status === 'SENT_BACK');
  const canWithdraw = own && r.lines.every((l) => l.status === 'WAITING' || l.status === 'SENT_BACK');
  const parts = r.lines.length;

  return (
    <article className={`${card} p-4`} aria-label={`Receipt from ${r.storeName}, ${dollars(r.total)}`}>
      {showShopper && r.shopperName && (
        <div className="mb-3 flex items-center gap-2">
          <Avatar name={r.shopperName} />
          <span className="text-sm font-semibold text-gray-900">{r.shopperName}</span>
        </div>
      )}
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0">
          <h3 className="truncate text-base font-semibold text-gray-900">{r.storeName}</h3>
          <p className="mt-0.5 text-sm text-gray-500">
            {dateText(r.purchasedOn)} · {parts} {parts === 1 ? 'part' : 'parts'}
          </p>
          {(r.noRepayment || r.fundPaid) && (
            <span className="mt-1.5 inline-block rounded-full bg-purple-50 px-2 py-0.5 text-xs font-medium text-purple-800 ring-1 ring-inset ring-purple-200">
              {r.fundPaid ? 'Paid by the fund' : 'Your contribution'}
            </span>
          )}
        </div>
        <div className="flex-shrink-0 text-right text-lg font-semibold tabular-nums text-gray-900">{dollars(r.total)}</div>
      </div>

      {sentBack.length > 0 && (
        <div className="mt-3 rounded-xl border border-red-200 bg-red-50 p-3 text-sm text-red-900">
          <div className="font-semibold">{own ? 'Sent back to you' : 'Sent back to the shopper'}</div>
          <ul className="mt-1 space-y-1">
            {sentBack.map((l) => (
              <li key={l.id}>
                {sentBack.length > 1 && <span className="font-medium">{lineFor(l)}: </span>}
                {l.sentBackReason ?? 'No reason given.'}
              </li>
            ))}
          </ul>
          {own && (
            <Link to={`/expenses/${r.id}/edit`} className={`${btn.danger} mt-3 min-h-[44px] w-full sm:w-auto`}>Fix</Link>
          )}
        </div>
      )}

      <ul className="mt-3 divide-y divide-gray-100 border-t border-gray-100">
        {r.lines.map((l) => (
          <li key={l.id} className="flex items-start justify-between gap-3 py-2.5">
            <div className="min-w-0 text-sm">
              <div className="font-medium text-gray-900">
                {lineFor(l)}
                {l.eventCancelled && <span className="ml-1.5 text-xs font-normal text-red-700">(cancelled)</span>}
              </div>
              <div className="text-gray-500">
                {l.categoryName ?? 'Category'} · <span className="tabular-nums">{dollars(l.amount)}</span>
              </div>
              {l.description && <div className="break-words text-gray-500">{l.description}</div>}
              {l.status === 'PAID' && l.paidOn && <div className="text-xs text-gray-500">Paid on {dateText(l.paidOn)}</div>}
            </div>
            <div className="flex-shrink-0 pt-0.5"><StatusPill tone={LINE_TONE[l.status]}>{LINE_TEXT[l.status]}</StatusPill></div>
          </li>
        ))}
      </ul>

      {r.note && <p className="mt-2 break-words text-sm text-gray-600"><span className="font-medium text-gray-700">Note:</span> {r.note}</p>}

      {(r.files.length > 0 || (own && !r.locked)) && (
        <div className="mt-3 flex flex-wrap items-center gap-2 border-t border-gray-100 pt-3">
          {r.files.map((f, i) => (
            <a key={f.id} href={fileUrl(f.id)} target="_blank" rel="noreferrer"
              className="inline-flex min-h-[44px] items-center rounded-lg px-2 text-sm font-medium text-purple-700 hover:bg-purple-50 hover:underline focus-visible:outline focus-visible:outline-2 focus-visible:outline-purple-600">
              {f.contentType === 'application/pdf' ? 'PDF' : 'Photo'} {r.files.length > 1 ? i + 1 : ''}
              <span className="sr-only"> (opens in a new tab)</span>
            </a>
          ))}
          {own && !r.locked && sentBack.length === 0 && !confirming && (
            <div className="ml-auto flex gap-2">
              <Link to={`/expenses/${r.id}/edit`} className={`${btn.secondary} min-h-[44px]`}>Change</Link>
              {canWithdraw && <button type="button" className={`${btn.secondary} min-h-[44px]`} onClick={() => setConfirming(true)}>Withdraw</button>}
            </div>
          )}
          {own && sentBack.length > 0 && canWithdraw && !confirming && (
            <button type="button" className={`${btn.secondary} ml-auto min-h-[44px]`} onClick={() => setConfirming(true)}>Withdraw</button>
          )}
        </div>
      )}

      {confirming && (
        <div className="mt-3 rounded-xl border border-gray-200 bg-gray-50 p-3 text-sm" role="group" aria-label="Withdraw this receipt">
          <p className="text-gray-800">Withdraw this receipt? It is removed with its photos, and nobody will review it.</p>
          <div className="mt-3 flex flex-wrap gap-2">
            <button type="button" className={`${btn.danger} min-h-[44px]`} disabled={withdrawing} onClick={onWithdraw}>
              {withdrawing ? 'Withdrawing…' : 'Withdraw'}
            </button>
            <button type="button" className={`${btn.secondary} min-h-[44px]`} disabled={withdrawing} onClick={() => setConfirming(false)}>Keep it</button>
          </div>
        </div>
      )}
    </article>
  );
}

/** "You may not open this", in the same lock card the finance screens use. */
export function NotAllowed({ title, children }: { title: string; children: ReactNode }) {
  return (
    <div className={`${card} mx-auto mt-6 max-w-lg p-8 text-center`}>
      <span className="mx-auto flex h-12 w-12 items-center justify-center rounded-full bg-amber-50 text-amber-700 ring-1 ring-inset ring-amber-200">
        <LockIcon className="h-6 w-6" />
      </span>
      <h1 className="mt-4 text-lg font-semibold text-gray-900">{title}</h1>
      <p className="mt-2 text-sm text-gray-700">{children}</p>
    </div>
  );
}
