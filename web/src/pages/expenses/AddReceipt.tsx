import { ReactNode, useEffect, useRef, useState } from 'react';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { todayIso } from '../../lib/finance';
import { errMsg } from '../../lib/webinars';
import {
  ExpenseOptions, LINE_TEXT, LINE_TONE, Line, Part, Receipt, centsText, centsToAmount, emptyPart, fileUrl, isShopper,
  lineFor, partsTotal, receiptForm, sendForm, shrinkImage, MAX_FILE_BYTES, FILE_TOO_LARGE, toCents, useExpenseOptions, useMine, useMyRoles, dollars,
} from '../../lib/expenses';
import { LockIcon, Notice, StatusPill, btn, card, dateText, field, label } from '../admin/finance/ui';
import PartsEditor, { partsReady } from './PartsEditor';
import { NotAllowed } from './ReceiptCard';

const ANOTHER = 'another';
const MAX_FILES = 3;

/** The server's own wording when it refuses an upload. */
const UPLOAD_REFUSALS = ['at most 3 files', '5 MB', 'file type is not supported', 'Add a photo'];
const isUploadRefusal = (message: string) => UPLOAD_REFUSALS.some((p) => message.includes(p));

type NewFile = { key: number; file: File; preview: string | null };

/** Add a receipt, or change or fix one already sent. Phone first. */
export default function AddReceipt() {
  const { id } = useParams();
  const editId = id ? Number(id) : null;
  const { roles, isLoading: rolesLoading } = useMyRoles();
  const allowed = isShopper(roles);
  const options = useExpenseOptions(false, allowed);
  const mine = useMine(allowed && editId !== null);
  const receipt = editId === null ? null : [...(mine.data?.open ?? []), ...(mine.data?.done ?? [])].find((r) => r.id === editId) ?? null;

  if (rolesLoading) return <Page><Skeleton /></Page>;
  if (!allowed) return <Page><NotAllowed title="Add a receipt">Only shoppers can add receipts.</NotAllowed></Page>;
  const error = options.error ?? mine.error;
  if (error) return <Page><Header editing={editId !== null} /><Notice tone="error">{errMsg(error)}</Notice></Page>;
  if (options.isLoading || (editId !== null && mine.isLoading)) return <Page><Header editing={editId !== null} /><Skeleton /></Page>;
  if (editId !== null && !receipt) {
    return <Page><Header editing /><Notice tone="error">This receipt was not found. It may have been withdrawn.</Notice></Page>;
  }
  return <Page><ReceiptForm key={editId ?? 'new'} options={options.data!} receipt={receipt} /></Page>;
}

function Page({ children }: { children: ReactNode }) {
  return <div className="mx-auto w-full max-w-lg space-y-4 px-4 py-5">{children}</div>;
}

function Skeleton() {
  return <div className={`${card} h-64 animate-pulse bg-gray-100`} aria-busy="true" aria-label="Loading" />;
}

function Header({ editing, fixing }: { editing: boolean; fixing?: boolean }) {
  return (
    <header className="flex items-center gap-2">
      <Link to="/expenses" className="-ml-2 inline-flex h-11 w-11 items-center justify-center rounded-full text-gray-700 hover:bg-gray-100 focus-visible:outline focus-visible:outline-2 focus-visible:outline-purple-600">
        <svg className="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true"><path d="M19 12H5m0 0 6-6m-6 6 6 6" /></svg>
        <span className="sr-only">Back to My expenses</span>
      </Link>
      <h1 className="text-xl font-bold tracking-tight text-gray-900">
        {fixing ? 'Fix a receipt' : editing ? 'Change a receipt' : 'Add a receipt'}
      </h1>
    </header>
  );
}

const amountText = (n: number) => centsText(Math.round(n * 100));
const toPart = (l: Line): Part => ({
  fundCode: l.fundCode, eventId: l.eventId, categoryId: l.categoryId, description: l.description ?? '', amount: amountText(l.amount),
});

function ReceiptForm({ options, receipt }: { options: ExpenseOptions; receipt: Receipt | null }) {
  const navigate = useNavigate();
  const qc = useQueryClient();
  // A receipt with a part approved: only the parts sent back may change.
  const fixLocked = !!receipt?.locked;
  const keptLines = fixLocked ? receipt!.lines.filter((l) => l.status !== 'SENT_BACK') : [];
  const sentBack = receipt?.lines.filter((l) => l.status === 'SENT_BACK') ?? [];

  const listed = receipt ? options.stores.find((s) => s.name === receipt.storeName) : undefined;
  const [storeChoice, setStoreChoice] = useState<string>(receipt ? (listed ? String(listed.id) : ANOTHER) : '');
  const [storeTyped, setStoreTyped] = useState(receipt && !listed ? receipt.storeName : '');
  const [purchasedOn, setPurchasedOn] = useState(receipt?.purchasedOn ?? todayIso());
  const [total, setTotal] = useState(receipt ? amountText(receipt.total) : '');
  const [noRepayment, setNoRepayment] = useState(receipt?.noRepayment ?? false);
  const [note, setNote] = useState(receipt?.note ?? '');
  const [parts, setParts] = useState<Part[]>(() =>
    receipt ? (fixLocked ? sentBack : receipt.lines).map(toPart) : [emptyPart()]);
  const [keepIds, setKeepIds] = useState<number[]>(receipt?.files.map((f) => f.id) ?? []);
  const [newFiles, setNewFiles] = useState<NewFile[]>([]);
  // Nothing to photograph (cash salaam, ikraam): the reason stands in for the photo.
  const [noFile, setNoFile] = useState(!!receipt && receipt.files.length === 0);
  const [noFileReason, setNoFileReason] = useState(receipt?.noFileReason ?? '');
  const [preparing, setPreparing] = useState(false);
  const [fileError, setFileError] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const nextKey = useRef(1);

  useEffect(() => () => newFiles.forEach((f) => f.preview && URL.revokeObjectURL(f.preview)), []); // eslint-disable-line react-hooks/exhaustive-deps

  // On a locked receipt the parts sent back must add up to what the approved parts leave.
  const keptCents = keptLines.reduce((s, l) => s + Math.round(l.amount * 100), 0);
  const partsTarget = fixLocked ? centsText(Math.round(receipt!.total * 100) - keptCents) : total;

  const fileCount = keepIds.length + newFiles.length;
  const totalCents = toCents(total);
  const storeOk = storeChoice !== '' && (storeChoice !== ANOTHER || storeTyped.trim() !== '');
  const addsUp = toCents(partsTarget) !== null && partsTotal(parts) === toCents(partsTarget);
  const ready = partsReady(parts, options) && addsUp && !preparing && (fixLocked || (
    (fileCount > 0 || (noFile && noFileReason.trim() !== '')) && totalCents !== null && totalCents > 0 && storeOk && purchasedOn !== '' && purchasedOn <= todayIso()));

  const addFiles = async (list: FileList | null, replace: boolean) => {
    if (!list || list.length === 0) return;
    setFileError(null);
    const room = replace ? MAX_FILES : MAX_FILES - fileCount;
    const picked = Array.from(list).slice(0, Math.max(0, room));
    if (list.length > picked.length) setFileError('A receipt can have at most 3 files.');
    setPreparing(true);
    try {
      const shrunk = await Promise.all(picked.map(shrinkImage));
      // Refused here rather than by the server, whose answer to an oversize upload is not readable.
      const fits = shrunk.filter((f) => f.size <= MAX_FILE_BYTES);
      if (fits.length < shrunk.length) setFileError(FILE_TOO_LARGE);
      if (fits.length === 0) return;
      const added = fits.map((file) => ({
        key: nextKey.current++, file, preview: file.type.startsWith('image/') ? URL.createObjectURL(file) : null,
      }));
      if (replace) {
        newFiles.forEach((f) => f.preview && URL.revokeObjectURL(f.preview));
        setKeepIds([]);
        setNewFiles(added);
      } else {
        setNewFiles((cur) => [...cur, ...added]);
      }
    } finally {
      setPreparing(false);
    }
  };

  const removeNew = (key: number) => setNewFiles((cur) => {
    cur.filter((f) => f.key === key).forEach((f) => f.preview && URL.revokeObjectURL(f.preview));
    return cur.filter((f) => f.key !== key);
  });

  const onTotal = (v: string) => {
    // With one part, its amount follows the total until the shopper types one of their own.
    if (!fixLocked && parts.length === 1 && (parts[0].amount === '' || parts[0].amount === total)) {
      setParts([{ ...parts[0], amount: v }]);
    }
    setTotal(v);
  };

  const save = useMutation({
    mutationFn: async () => {
      // A typed name that matches a listed store is sent as that store, so the receipt reads the same later.
      const typedMatch = options.stores.find((s) => s.name.toLowerCase() === storeTyped.trim().toLowerCase());
      const storeId = storeChoice === ANOTHER ? typedMatch?.id ?? null : Number(storeChoice);
      const data = {
        storeId: fixLocked ? listed?.id ?? null : storeId,
        storeName: fixLocked ? receipt!.storeName : storeChoice === ANOTHER && !typedMatch ? storeTyped.trim() : null,
        purchasedOn: fixLocked ? receipt!.purchasedOn : purchasedOn,
        total: fixLocked ? receipt!.total : centsToAmount(totalCents ?? 0),
        note: note.trim() || null,
        noRepayment: fixLocked ? receipt!.noRepayment : noRepayment,
        parts: parts.map((p) => ({
          fundCode: p.fundCode, eventId: p.eventId, categoryId: p.categoryId,
          description: p.description.trim() || null, amount: centsToAmount(toCents(p.amount) ?? 0),
        })),
        keepFileIds: receipt ? keepIds : null,
        noFileReason: fileCount === 0 && noFile ? noFileReason.trim() : null,
      };
      const body = receiptForm(data, newFiles.map((f) => f.file));
      return receipt
        ? sendForm<Receipt>('PUT', `/expenses/receipts/${receipt.id}`, body)
        : sendForm<Receipt>('POST', '/expenses/receipts', body);
    },
    onSuccess: () => {
      qc.invalidateQueries({ queryKey: ['expenses-mine'] });
      qc.invalidateQueries({ queryKey: ['expenses-team'] });
      qc.invalidateQueries({ queryKey: ['expenses-options'] });
      navigate('/expenses', { state: { saved: receipt ? 'Your changes were sent for review.' : 'Your receipt was sent for review.' } });
    },
    onError: (e) => {
      const message = errMsg(e);
      // An upload refusal is explained beside the files when they are on screen; every other
      // refusal, and an upload refusal while fixing a locked receipt (no files card), goes under the button.
      if (!fixLocked && isUploadRefusal(message)) { setFileError(message); setError(null); }
      else { setError(message); setFileError(null); }
    },
  });

  return (
    <form className="space-y-4" onSubmit={(e) => { e.preventDefault(); if (ready) save.mutate(); }} noValidate>
      <Header editing={!!receipt} fixing={sentBack.length > 0} />

      {sentBack.length > 0 && (
        <div className="rounded-xl border border-red-200 bg-red-50 p-3 text-sm text-red-900">
          <div className="font-semibold">Sent back to you</div>
          <ul className="mt-1 space-y-1">
            {sentBack.map((l) => <li key={l.id}><span className="font-medium">{lineFor(l)}:</span> {l.sentBackReason ?? 'No reason given.'}</li>)}
          </ul>
        </div>
      )}

      {fixLocked ? (
        <LockedSummary receipt={receipt!} kept={keptLines} />
      ) : (
        <>
          <FilesCard receipt={receipt} keepIds={keepIds} setKeepIds={setKeepIds} newFiles={newFiles} removeNew={removeNew}
            addFiles={addFiles} preparing={preparing} error={fileError}
            noFile={noFile} setNoFile={setNoFile} noFileReason={noFileReason} setNoFileReason={setNoFileReason} />

          <div className={`${card} space-y-4 p-4`}>
            <div>
              <label htmlFor="r-total" className={label}>Total paid</label>
              <div className="relative mt-1">
                <span className="pointer-events-none absolute left-3 top-1/2 -translate-y-1/2 text-2xl font-semibold text-gray-400" aria-hidden="true">$</span>
                <input id="r-total" inputMode="decimal" autoComplete="off" placeholder="0.00" value={total} onChange={(e) => onTotal(e.target.value)}
                  className={`${field} h-14 pl-8 text-2xl font-semibold tabular-nums`}
                  aria-invalid={total.trim() !== '' && (totalCents === null || totalCents === 0)} />
              </div>
              {total.trim() !== '' && (totalCents === null || totalCents === 0) && (
                <p className="mt-1 text-sm text-red-700">Type the total above zero, with at most two decimals.</p>
              )}
            </div>
            <div className="grid grid-cols-1 gap-3 min-[360px]:grid-cols-2">
              <div className="min-w-0">
                <label htmlFor="r-store" className={label}>Store</label>
                <select id="r-store" className={`${field} mt-1`} value={storeChoice} onChange={(e) => setStoreChoice(e.target.value)}>
                  <option value="" disabled>Choose…</option>
                  {options.stores.map((s) => <option key={s.id} value={String(s.id)}>{s.name}</option>)}
                  <option value={ANOTHER}>Another store…</option>
                </select>
              </div>
              <div className="min-w-0">
                <label htmlFor="r-date" className={label}>Bought on</label>
                <input id="r-date" type="date" className={`${field} mt-1`} value={purchasedOn} max={todayIso()}
                  onChange={(e) => setPurchasedOn(e.target.value)} />
              </div>
            </div>
            {storeChoice === ANOTHER && (
              <div>
                <label htmlFor="r-store-name" className={label}>Store name</label>
                <input id="r-store-name" className={`${field} mt-1`} maxLength={100} value={storeTyped} autoFocus={!receipt}
                  onChange={(e) => setStoreTyped(e.target.value)} />
              </div>
            )}
            <label className="flex min-h-[44px] cursor-pointer items-center gap-3 text-sm text-gray-800">
              <input type="checkbox" className="h-5 w-5 rounded border-gray-300 text-purple-700 focus:ring-purple-500"
                checked={noRepayment} onChange={(e) => setNoRepayment(e.target.checked)} />
              Do not repay me, this is my contribution
            </label>
          </div>
        </>
      )}

      <section aria-labelledby="parts-heading" className="space-y-3">
        <div>
          <h2 id="parts-heading" className="text-base font-semibold text-gray-900">
            {fixLocked ? 'Fix the parts sent back' : 'What was it for?'}
          </h2>
          <p className="mt-0.5 text-sm text-gray-500">
            {fixLocked
              ? `The approved parts stay as they are. These parts must add up to ${dollars(toCents(partsTarget)! / 100)}.`
              : 'Most receipts are for one thing. Add another part only when one receipt mixes things.'}
          </p>
        </div>
        <PartsEditor options={options} total={partsTarget} parts={parts} onChange={setParts} />
      </section>

      <div>
        <label htmlFor="r-note" className={label}>Note <span className="font-normal text-gray-500">(optional)</span></label>
        <textarea id="r-note" rows={2} maxLength={500} value={note} onChange={(e) => setNote(e.target.value)}
          className={`${field} mt-1 h-auto py-2`} />
      </div>

      {error && <Notice tone="error">{error}</Notice>}

      <div>
        <button type="submit" className={`${btn.primary} min-h-[48px] w-full text-base`} disabled={!ready || save.isPending}>
          {save.isPending ? 'Sending…' : 'Submit for review'}
        </button>
        <p className="mt-2 text-center text-xs text-gray-500">Each part goes to its own treasurer, FMB or Niyaz.</p>
      </div>
    </form>
  );
}

function LockedSummary({ receipt: r, kept }: { receipt: Receipt; kept: Line[] }) {
  return (
    <div className={`${card} p-4`}>
      <div className="flex items-start justify-between gap-3">
        <div className="min-w-0">
          <div className="truncate font-semibold text-gray-900">{r.storeName}</div>
          <div className="text-sm text-gray-500">{dateText(r.purchasedOn)}</div>
        </div>
        <div className="text-lg font-semibold tabular-nums text-gray-900">{dollars(r.total)}</div>
      </div>
      <p className="mt-2 flex items-center gap-1.5 text-xs text-gray-500">
        <LockIcon className="h-3.5 w-3.5" /> Part of this receipt is approved, so the store, date, total and photos stay as they are.
      </p>
      <ul className="mt-2 divide-y divide-gray-100 border-t border-gray-100">
        {kept.map((l) => (
          <li key={l.id} className="flex items-start justify-between gap-3 py-2 text-sm">
            <div className="min-w-0">
              <div className="font-medium text-gray-900">{lineFor(l)}</div>
              <div className="text-gray-500">{l.categoryName} · {dollars(l.amount)}</div>
            </div>
            <StatusPill tone={LINE_TONE[l.status]}>{LINE_TEXT[l.status]}</StatusPill>
          </li>
        ))}
      </ul>
    </div>
  );
}

function FilesCard({ receipt, keepIds, setKeepIds, newFiles, removeNew, addFiles, preparing, error, noFile, setNoFile, noFileReason, setNoFileReason }: {
  receipt: Receipt | null;
  keepIds: number[];
  setKeepIds: (ids: number[]) => void;
  newFiles: NewFile[];
  removeNew: (key: number) => void;
  addFiles: (list: FileList | null, replace: boolean) => void;
  preparing: boolean;
  error: string | null;
  noFile: boolean;
  setNoFile: (v: boolean) => void;
  noFileReason: string;
  setNoFileReason: (v: string) => void;
}) {
  const kept = receipt?.files.filter((f) => keepIds.includes(f.id)) ?? [];
  const count = kept.length + newFiles.length;
  const picker = 'relative inline-flex min-h-[44px] cursor-pointer items-center justify-center gap-2 rounded-lg px-4 text-sm font-semibold focus-within:outline focus-within:outline-2 focus-within:outline-offset-2 focus-within:outline-purple-600';
  const fileInput = (props: { capture?: boolean; replace?: boolean; text: string; primary?: boolean }) => (
    <label className={`${picker} ${props.primary ? 'bg-purple-700 text-white hover:bg-purple-800' : 'border border-gray-300 bg-white text-gray-700 hover:bg-gray-50'}`}>
      {props.text}
      <input type="file" className="sr-only" accept={props.capture ? 'image/*' : 'image/*,application/pdf'}
        {...(props.capture ? { capture: 'environment' as const } : {})} multiple={!props.capture}
        onChange={(e) => { addFiles(e.target.files, !!props.replace); e.target.value = ''; }} />
    </label>
  );

  return (
    <section className={`${card} p-4`} aria-labelledby="files-heading">
      <h2 id="files-heading" className="text-sm font-semibold text-gray-900">
        {count === 0 ? 'Photo of the receipt' : count === 1 ? 'Photo added' : `${count} files added`}
      </h2>
      {count > 0 && (
        <ul className="mt-3 flex flex-wrap gap-3">
          {kept.map((f) => (
            <li key={`k${f.id}`} className="relative">
              <a href={fileUrl(f.id)} target="_blank" rel="noreferrer" className="block h-20 w-20 overflow-hidden rounded-lg border border-gray-200 bg-gray-50">
                {f.contentType === 'application/pdf'
                  ? <span className="flex h-full items-center justify-center text-xs font-semibold text-gray-600">PDF</span>
                  : <img src={fileUrl(f.id)} alt="Receipt photo" className="h-full w-full object-cover" />}
                <span className="sr-only"> (opens in a new tab)</span>
              </a>
              <RemoveButton onClick={() => setKeepIds(keepIds.filter((k) => k !== f.id))} />
            </li>
          ))}
          {newFiles.map((f) => (
            <li key={f.key} className="relative">
              <div className="h-20 w-20 overflow-hidden rounded-lg border border-gray-200 bg-gray-50">
                {f.preview
                  ? <img src={f.preview} alt={`New file ${f.file.name}`} className="h-full w-full object-cover" />
                  : <span className="flex h-full items-center justify-center text-xs font-semibold text-gray-600">PDF</span>}
              </div>
              <RemoveButton onClick={() => removeNew(f.key)} />
            </li>
          ))}
        </ul>
      )}
      <div className="mt-3 flex flex-wrap gap-2">
        {count === 0 && fileInput({ capture: true, text: 'Take a photo', primary: true })}
        {count === 1 && fileInput({ capture: true, replace: true, text: 'Retake photo' })}
        {count < MAX_FILES && fileInput({ text: count === 0 ? 'Choose a file' : 'Add a page' })}
      </div>
      {preparing && <p className="mt-2 text-sm text-gray-500" role="status">Preparing the photo…</p>}
      {error && <p className="mt-2 text-sm font-medium text-red-700" role="alert">{error}</p>}
      {count > 0 || !noFile
        ? <p className="mt-2 text-xs text-gray-500">Make sure the store and the total can be read.</p>
        : null}
      {count === 0 && (noFile ? (
        <div className="mt-3 rounded-xl border border-amber-200 bg-amber-50 p-3">
          <label htmlFor="r-no-file" className="block text-sm font-medium text-amber-900">Why is there no receipt?</label>
          <textarea id="r-no-file" rows={2} maxLength={300} value={noFileReason} onChange={(e) => setNoFileReason(e.target.value)}
            placeholder="For example: cash salaam, no receipt is given"
            className="mt-1 w-full rounded-xl border border-amber-300 bg-white px-3 py-2 text-base text-gray-900 placeholder:text-gray-400 focus:border-purple-500 focus:outline-none focus:ring-2 focus:ring-purple-100" />
          <p className="mt-1 text-xs text-amber-900">The treasurer will see this in place of the photo.</p>
          <button type="button" onClick={() => setNoFile(false)}
            className="mt-1 inline-flex min-h-[44px] items-center rounded text-sm font-medium text-purple-700 hover:underline focus-visible:outline focus-visible:outline-2 focus-visible:outline-purple-600">
            I have a receipt after all
          </button>
        </div>
      ) : (
        <button type="button" onClick={() => setNoFile(true)}
          className="mt-1 inline-flex min-h-[44px] items-center rounded text-sm font-medium text-purple-700 hover:underline focus-visible:outline focus-visible:outline-2 focus-visible:outline-purple-600">
          I have no receipt for this
        </button>
      ))}
    </section>
  );
}

function RemoveButton({ onClick }: { onClick: () => void }) {
  return (
    <button type="button" onClick={onClick}
      className="absolute -right-3 -top-3 inline-flex h-11 w-11 items-center justify-center rounded-full focus-visible:outline focus-visible:outline-2 focus-visible:outline-purple-600">
      <span className="flex h-6 w-6 items-center justify-center rounded-full bg-gray-900 text-white shadow" aria-hidden="true">×</span>
      <span className="sr-only">Remove this file</span>
    </button>
  );
}
