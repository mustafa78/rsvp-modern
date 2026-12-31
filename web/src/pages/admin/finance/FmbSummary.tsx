import { useQuery } from '@tanstack/react-query';
import { api } from '../../../api/client';
import { METHOD_TEXT, PayStatus, Position, STATUS_TEXT, Summary, money, useFmb } from '../../../lib/finance';
import { errMsg } from '../../../lib/webinars';
import FinanceShell from './FinanceShell';
import { Notice, card, table } from './ui';

const STATUS_BAR: Record<PayStatus, string> = { PAID: 'bg-emerald-500', PART_PAID: 'bg-amber-400', UNPAID: 'bg-red-400', NOT_DONE: 'bg-gray-300' };

/** The year at a glance: what was pledged, what has come in, what is still due. */
export default function FmbSummary() {
  const fmb = useFmb();
  const yearId = fmb.year?.id;
  const { data, error, isLoading } = useQuery<Summary>({
    queryKey: ['finance-summary', yearId],
    queryFn: async () => (await api.get(`/finance/FMB/years/${yearId}/summary`)).data,
    enabled: !!yearId,
  });

  const pct = (p: Position) => (p.pledged > 0 ? Math.min(100, Math.round((100 * p.collected) / p.pledged)) : 0);
  const lines: [string, Position][] = data
    ? [['Takhmeen', data.takhmeen], ['Zabihat', data.zabihat], ['Fateha thaali and hoob', data.other]]
    : [];
  const received = data ? data.byMethod.reduce((sum, m) => sum + m.amount, 0) : 0;

  return (
    <FinanceShell fmb={fmb} title="Collection summary" subtitle="What was pledged for the year, what has been received, and what is still due.">
      <div className="space-y-5">
        {error && <Notice tone="error">{errMsg(error)}</Notice>}
        {isLoading && <div className={`${card} h-40 animate-pulse bg-gray-100`} aria-busy="true" />}

        {data && (
          <>
            <section className={`${card} p-5 sm:p-6`} aria-label="Year totals">
              <div className="grid grid-cols-1 gap-5 sm:grid-cols-3">
                <Figure label="Pledged" value={money(data.total.pledged)} />
                <Figure label="Received" value={money(data.total.collected)} tone="text-emerald-700" />
                <Figure label="Still due" value={money(data.total.outstanding)} />
              </div>
              <div className="mt-5 flex items-center gap-3">
                <div className="h-2.5 flex-1 overflow-hidden rounded-full bg-gray-100" role="progressbar" aria-valuemin={0} aria-valuemax={100} aria-valuenow={pct(data.total)}
                  aria-label={`${pct(data.total)}% of what was pledged has been received`}>
                  <div className="h-full rounded-full bg-emerald-500" style={{ width: `${pct(data.total)}%` }} />
                </div>
                <span className="text-sm font-semibold tabular-nums text-gray-700">{pct(data.total)}% received</span>
              </div>
            </section>

            <section className={table.wrap}>
              <div className="relative overflow-x-auto">
                <table className="min-w-full text-sm">
                  <thead className={table.head}>
                    <tr>
                      <th className={table.th}>Where it comes from</th>
                      <th className={`${table.th} text-right`}>Pledged</th>
                      <th className={`${table.th} text-right`}>Received</th>
                      <th className={`${table.th} text-right`}>Still due</th>
                      <th className={`${table.th} w-48`}>Received so far</th>
                    </tr>
                  </thead>
                  <tbody className={table.body}>
                    {lines.map(([name, p]) => (
                      <tr key={name} className={table.row}>
                        <td className={`${table.td} font-medium text-gray-900`}>{name}</td>
                        <td className={`${table.td} text-right tabular-nums`}>{money(p.pledged)}</td>
                        <td className={`${table.td} text-right tabular-nums`}>{money(p.collected)}</td>
                        <td className={`${table.td} text-right font-semibold tabular-nums`}>{money(p.outstanding)}</td>
                        <td className={table.td}>
                          <div className="flex items-center gap-2">
                            <div className="h-1.5 flex-1 overflow-hidden rounded-full bg-gray-100"><div className="h-full rounded-full bg-emerald-500" style={{ width: `${pct(p)}%` }} /></div>
                            <span className="w-9 text-right text-xs tabular-nums text-gray-500">{pct(p)}%</span>
                          </div>
                        </td>
                      </tr>
                    ))}
                  </tbody>
                  <tfoot className="border-t border-gray-200 bg-gray-50/80">
                    <tr>
                      <td className={`${table.td} font-semibold text-gray-900`}>Total</td>
                      <td className={`${table.td} text-right font-semibold tabular-nums`}>{money(data.total.pledged)}</td>
                      <td className={`${table.td} text-right font-semibold tabular-nums`}>{money(data.total.collected)}</td>
                      <td className={`${table.td} text-right font-semibold tabular-nums`}>{money(data.total.outstanding)}</td>
                      <td className={table.td} />
                    </tr>
                  </tfoot>
                </table>
              </div>
            </section>

            <div className="grid grid-cols-1 gap-5 lg:grid-cols-2">
              <section className={`${card} p-5 sm:p-6`}>
                <h2 className="font-semibold text-gray-900">Families</h2>
                <p className="mt-0.5 text-sm text-gray-500">{data.families} heads of family, by where their takhmeen and Zabihat stand.</p>
                <div className="mt-4 flex h-3 overflow-hidden rounded-full bg-gray-100" aria-hidden="true">
                  {data.statuses.filter((s) => s.families > 0).map((s) => (
                    <div key={s.status} className={`${STATUS_BAR[s.status]} border-r-2 border-white last:border-r-0`} style={{ width: `${(100 * s.families) / Math.max(1, data.families)}%` }} />
                  ))}
                </div>
                <dl className="mt-4 grid grid-cols-2 gap-x-6 gap-y-3 text-sm">
                  {data.statuses.map((s) => (
                    <div key={s.status} className="flex items-center justify-between gap-2">
                      <dt className="flex items-center gap-2 text-gray-600"><span className={`h-2.5 w-2.5 rounded-full ${STATUS_BAR[s.status]}`} aria-hidden="true" />{STATUS_TEXT[s.status]}</dt>
                      <dd className="font-semibold tabular-nums text-gray-900">{s.families}</dd>
                    </div>
                  ))}
                </dl>
              </section>

              <section className={table.wrap}>
                <div className="border-b border-gray-100 px-5 py-4 sm:px-6">
                  <h2 className="font-semibold text-gray-900">How it was paid</h2>
                </div>
                <table className="min-w-full text-sm">
                  <thead className={table.head}>
                    <tr><th className={table.th}>Method</th><th className={`${table.th} text-right`}>Payments</th><th className={`${table.th} text-right`}>Amount</th></tr>
                  </thead>
                  <tbody className={table.body}>
                    {data.byMethod.map((m) => (
                      <tr key={m.method} className={table.row}>
                        <td className={`${table.td} text-gray-900`}>
                          {METHOD_TEXT[m.method] ?? m.method}
                          {m.method === 'NOT_RECORDED' && <span className="ml-2 text-xs text-gray-500">from the spreadsheet</span>}
                        </td>
                        <td className={`${table.td} text-right tabular-nums text-gray-700`}>{m.count}</td>
                        <td className={`${table.td} text-right font-semibold tabular-nums`}>{money(m.amount)}</td>
                      </tr>
                    ))}
                  </tbody>
                  <tfoot className="border-t border-gray-200 bg-gray-50/80">
                    <tr>
                      <td className={`${table.td} font-semibold text-gray-900`} colSpan={2}>Total received</td>
                      <td className={`${table.td} text-right font-semibold tabular-nums`}>{money(received)}</td>
                    </tr>
                  </tfoot>
                </table>
              </section>
            </div>
            <p className="text-xs text-gray-500">"Still due" adds up balances that are owed. A family that has paid more than its takhmeen does not reduce it.</p>
          </>
        )}
      </div>
    </FinanceShell>
  );
}

function Figure({ label, value, tone = 'text-gray-900' }: { label: string; value: string; tone?: string }) {
  return (
    <div>
      <div className="text-xs font-medium uppercase tracking-wide text-gray-500">{label}</div>
      <div className={`mt-1 text-3xl font-bold tracking-tight tabular-nums ${tone}`}>{value}</div>
    </div>
  );
}
