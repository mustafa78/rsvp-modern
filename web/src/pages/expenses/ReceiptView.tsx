import { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { api } from '../../api/client';
import { ClaimLine, LINE_TEXT, LINE_TONE, Receipt, dollars, fileUrl, fundShort, lineFor, myRecordUrl, recordUrl } from '../../lib/expenses';
import { errMsg } from '../../lib/webinars';
import { Notice, StatusPill, btn, dateText } from '../admin/finance/ui';

/**
 * The whole claim in one place: who, where, when, how much, every part with its status, and the
 * photos beside them. Read only; it opens over the list it was asked from.
 */
export default function ReceiptView({ receipt: r, fundCode, own = false, onClose }: {
  receipt: Receipt;
  /** The person signed in submitted this receipt, so its payment records are theirs to download. */
  own?: boolean;
  /** On a fund's screens: the parts of other funds are shown greyed. */
  fundCode?: string;
  onClose: () => void;
}) {
  return (
    <Frame title={r.fundPaid ? r.storeName : `Receipt from ${r.storeName}`} onClose={onClose}>
      <div className="grid gap-6 lg:grid-cols-2">
        <div className="min-w-0 space-y-4">
          <dl className="grid grid-cols-2 gap-x-4 gap-y-3 text-sm">
            <Fact label="Total"><span className="text-xl font-bold tabular-nums text-gray-900">{dollars(r.total)}</span></Fact>
            <Fact label="Date">{dateText(r.purchasedOn)}</Fact>
            <Fact label={r.fundPaid ? 'Recorded by' : 'Submitted by'}>{r.shopperName ?? 'Unknown person'}</Fact>
            <Fact label="Repayment">
              {r.fundPaid ? 'Paid from the fund' : r.noRepayment ? 'A contribution, not repaid' : 'To be repaid'}
            </Fact>
          </dl>

          <section aria-labelledby="view-parts">
            <h3 id="view-parts" className="text-[11px] font-semibold uppercase tracking-wider text-gray-500">
              {r.lines.length === 1 ? 'What it was for' : `Split into ${r.lines.length} parts`}
            </h3>
            <ul className="mt-1 divide-y divide-gray-100 border-y border-gray-100">
              {r.lines.map((l) => {
                const other = !!fundCode && l.fundCode !== fundCode;
                return (
                  <li key={l.id} className={`flex items-start justify-between gap-3 py-2.5 ${other ? 'opacity-60' : ''}`}>
                    <div className="min-w-0 text-sm">
                      <div className="font-medium text-gray-900">
                        {lineFor(l)}
                        {l.eventCancelled && <span className="ml-1.5 text-xs font-normal text-red-700">(cancelled)</span>}
                        {other && <span className="ml-1.5 text-xs font-normal text-gray-500">({l.fundName ?? 'another fund'})</span>}
                      </div>
                      <div className="text-gray-500">{l.categoryName ?? 'Category'}</div>
                      {l.description && <div className="break-words text-gray-500">{l.description}</div>}
                      {l.status === 'SENT_BACK' && (
                        <div className="mt-1 break-words text-red-800">Sent back: {l.sentBackReason ?? 'no reason given'}</div>
                      )}
                      {l.status === 'DECLINED' && (
                        <div className="mt-1 break-words text-red-800">Not approved: {l.declinedReason ?? 'no reason given'}</div>
                      )}
                      {l.status === 'PAID' && l.paidOn && (
                        <div className="text-xs text-gray-500">
                          Paid on {dateText(l.paidOn)}
                          {l.payoutId !== null && (own || (!!fundCode && l.fundCode === fundCode)) && (
                            <> · <a href={own ? myRecordUrl(l.payoutId) : recordUrl(fundCode!, l.payoutId)}
                              className="font-medium text-purple-700 hover:underline">Payment record<span className="sr-only"> (PDF)</span></a></>
                          )}
                        </div>
                      )}
                    </div>
                    <div className="flex flex-shrink-0 flex-col items-end gap-1">
                      <span className="font-semibold tabular-nums text-gray-900">{dollars(l.amount)}</span>
                      <StatusPill tone={LINE_TONE[l.status]}>{LINE_TEXT[l.status]}</StatusPill>
                    </div>
                  </li>
                );
              })}
            </ul>
          </section>

          {r.note && (
            <p className="break-words text-sm text-gray-600"><span className="font-medium text-gray-700">Note:</span> {r.note}</p>
          )}

          {r.shopperClaim && <OriginalClaim claim={r.shopperClaim} name={r.shopperName} />}
        </div>

        <Files receipt={r} />
      </div>
    </Frame>
  );
}

/** The same view, for a screen that knows only the receipt's id: a fund's list of expense lines. */
export function FundReceiptView({ code, receiptId, onClose }: { code: string; receiptId: number; onClose: () => void }) {
  const q = useQuery<{ receipt: Receipt }>({
    queryKey: ['finance-expense-receipt', code, receiptId],
    queryFn: async () => (await api.get(`/finance/${code}/expenses/receipts/${receiptId}`)).data,
    retry: false,
  });
  if (q.data) return <ReceiptView receipt={q.data.receipt} fundCode={code} onClose={onClose} />;
  return (
    <Frame title="Receipt" onClose={onClose}>
      {q.error
        ? <Notice tone="error">{errMsg(q.error)}</Notice>
        : <div className="h-48 animate-pulse rounded-xl bg-gray-100" aria-busy="true" aria-label="Loading" />}
    </Frame>
  );
}

/** What the shopper claimed, shown whenever a treasurer has changed the split, so the change hides nothing. */
export function OriginalClaim({ claim, name }: { claim: ClaimLine[]; name: string | null }) {
  return (
    <section aria-label="The original claim" className="rounded-xl border border-blue-200 bg-blue-50 p-3 text-sm text-blue-950">
      <div className="font-semibold">The treasurer changed how this is split</div>
      <p className="mt-0.5 text-blue-900">{name ?? 'The shopper'} claimed it as:</p>
      <ul className="mt-2 space-y-1">
        {claim.map((c, i) => (
          <li key={i} className="flex items-start justify-between gap-3">
            <span className="min-w-0 break-words">
              {c.forLabel ?? `${fundShort(c.fundCode, c.fundName)}, general`} · {c.categoryName ?? 'Category'}
              {c.description ? ` · ${c.description}` : ''}
            </span>
            <span className="flex-shrink-0 font-medium tabular-nums">{dollars(c.amount)}</span>
          </li>
        ))}
      </ul>
    </section>
  );
}

function Fact({ label, children }: { label: string; children: React.ReactNode }) {
  return (
    <div className="min-w-0">
      <dt className="text-[11px] font-semibold uppercase tracking-wider text-gray-500">{label}</dt>
      <dd className="mt-0.5 break-words text-gray-900">{children}</dd>
    </div>
  );
}

function Frame({ title, onClose, children }: { title: string; onClose: () => void; children: React.ReactNode }) {
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') onClose(); };
    window.addEventListener('keydown', onKey);
    const overflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';
    return () => { window.removeEventListener('keydown', onKey); document.body.style.overflow = overflow; };
  }, [onClose]);
  return (
    <div className="fixed inset-0 z-50 flex items-end justify-center bg-gray-900/50 backdrop-blur-sm sm:items-center sm:p-4"
      role="dialog" aria-modal="true" aria-labelledby="receipt-view-title"
      onClick={(e) => { if (e.target === e.currentTarget) onClose(); }}>
      <div className="flex max-h-[92vh] w-full max-w-4xl flex-col rounded-t-2xl bg-white shadow-xl sm:rounded-2xl">
        <header className="flex items-center justify-between gap-3 border-b border-gray-100 px-5 py-3 sm:px-6">
          <h2 id="receipt-view-title" className="min-w-0 truncate text-lg font-semibold text-gray-900">{title}</h2>
          <button type="button" onClick={onClose} autoFocus className={`${btn.secondary} min-h-[44px] flex-shrink-0`}>Close</button>
        </header>
        <div className="overflow-y-auto px-5 py-5 sm:px-6">{children}</div>
      </div>
    </div>
  );
}

/** The photos shown inline, one at a time; a PDF as a link. With no file, the reason given for that. */
function Files({ receipt: r }: { receipt: Receipt }) {
  const [at, setAt] = useState(0);
  const f = r.files[at] ?? null;
  if (!f) return <NoFile reason={r.noFileReason} />;
  const pdf = f.contentType === 'application/pdf';
  return (
    <section aria-label="Receipt photo" className="min-w-0">
      {r.files.length > 1 && (
        <div className="mb-2 flex flex-wrap gap-2" role="group" aria-label="Files">
          {r.files.map((x, i) => (
            <button key={x.id} type="button" aria-pressed={i === at} onClick={() => setAt(i)}
              className={`min-h-[44px] rounded-lg px-3 text-sm font-medium ${i === at ? 'bg-purple-100 text-purple-800' : 'bg-gray-100 text-gray-700 hover:bg-gray-200'}`}>
              {x.contentType === 'application/pdf' ? 'PDF' : 'Photo'} {i + 1}
            </button>
          ))}
        </div>
      )}
      {pdf ? (
        <a href={fileUrl(f.id)} target="_blank" rel="noreferrer"
          className="flex min-h-[12rem] flex-col items-center justify-center rounded-xl border border-gray-200 bg-gray-50 text-sm font-medium text-purple-700 hover:underline">
          Open the PDF<span className="sr-only"> (opens in a new tab)</span>
        </a>
      ) : (
        <a href={fileUrl(f.id)} target="_blank" rel="noreferrer" className="block">
          <img src={fileUrl(f.id)} alt={`Receipt from ${r.storeName}`}
            className="max-h-[32rem] w-full rounded-xl border border-gray-200 bg-gray-50 object-contain" />
          <span className="sr-only">Open the photo full size (opens in a new tab)</span>
        </a>
      )}
      {!pdf && <p className="mt-2 text-xs text-gray-500">Click the photo to open it full size.</p>}
    </section>
  );
}

/** Where the photo would be, for a receipt that has none. */
export function NoFile({ reason }: { reason: string | null }) {
  return (
    <section aria-label="No receipt photo" className="flex min-h-[12rem] flex-col justify-center rounded-xl border border-amber-200 bg-amber-50 p-4 text-sm text-amber-900">
      <div className="font-semibold">No receipt attached</div>
      <p className="mt-1 break-words">{reason ? `Reason given: ${reason}` : 'No photo or PDF was added.'}</p>
    </section>
  );
}
