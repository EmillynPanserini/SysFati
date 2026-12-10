import { useEffect, useRef, useState } from 'react'
import { useNavigate } from 'react-router'
import { Alert, Button, Dialog, ErrorState, Input, Loading, Select, useCooldown } from '../../components/ui'
import { readField, useCommand } from '../../hooks/use-command'
import { WriteOutcomeUnknown } from '../../lib/http'
import { useSession } from '../auth/session'
import { useCompanyContext } from '../companies/context'
import { AccountPicker, BalanceSummary, DateValue, useDraftGuard } from './Controls'
import { eligible, readAmount, totals } from './model'
import { useAccounting, usePlan } from './queries'
import type { Entry, LineInput } from './types'

type Payload = { data: string; historico: string; partidas: (LineInput & { historico?: string })[] }
type Operation = { id: string; dados: Payload }

export function SimpleEntryDialog({ onClose }: { onClose: () => void }) {
  const { company, period, years, select } = useCompanyContext()
  const { user } = useSession()
  const plan = usePlan(company?.id ?? '')
  const { http, base, invalidate } = useAccounting(company?.id ?? '')
  const command = useCommand()
  const cooldown = useCooldown(command.retryAt)
  const navigate = useNavigate()
  const mounted = useRef(true)
  useEffect(() => { mounted.current = true; return () => { mounted.current = false } }, [])
  // Idempotência: o identificador da operação nasce uma vez e é reaproveitado em reenvios. A operação
  // pendente fica em sessionStorage (por usuário e empresa) para sobreviver a recarga; se a resposta se perder
  // (WriteOutcomeUnknown), o modal oferece consultar/reenviar a MESMA operação em vez de criar outra, e o
  // servidor devolve o lançamento já confirmado. Só um erro definitivo descarta a operação guardada.
  const storageKey = `sysfati:operacao:${user!.usuarioId}:${company?.id}`
  const [saved, setSaved] = useState<Operation | undefined>(() => {
    try { return JSON.parse(sessionStorage.getItem(storageKey) ?? 'null') ?? undefined } catch { return undefined }
  })
  const [id] = useState(() => saved?.id ?? crypto.randomUUID())
  const [advanced, setAdvanced] = useState(false)
  const [rows, setRows] = useState([0, 1])
  const [lines, setLines] = useState<LineInput[]>([])
  const [dirty, setDirty] = useState(false)
  const [date, setDate] = useState(period?.inicio ?? '')
  const release = useDraftGuard(dirty, command.pending)
  const sum = totals(lines)
  const balanced = lines.length >= 2 && sum.debit > 0n && sum.debit === sum.credit
  const dateYear = years.data?.find(y => String(y.ano) === date.slice(0, 4))
  const accounts = plan.data?.contas.filter(eligible) ?? []
  const close = () => {
    if (!command.pending && (saved || !dirty || window.confirm('Descartar os dados não enviados?'))) { release(); onClose() }
  }
  const readLines = (data: FormData, selectedRows = rows): Payload['partidas'] => advanced
    ? selectedRows.map(row => ({ contaId: readField(data, `conta-${row}`), tipo: readField(data, `tipo-${row}`) === 'CREDITO' ? 'CREDITO' : 'DEBITO',
      valor: readAmount(readField(data, `valor-${row}`)), historico: readField(data, `historico-${row}`) || undefined }))
    : [{ contaId: readField(data, 'debito'), tipo: 'DEBITO', valor: readAmount(readField(data, 'valor')) },
      { contaId: readField(data, 'credito'), tipo: 'CREDITO', valor: readAmount(readField(data, 'valor')) }]
  const finish = async (entry: Entry) => {
    sessionStorage.removeItem(storageKey)
    release()
    await invalidate()
    if (!mounted.current) return
    select({ companyId: entry.empresaId, yearId: entry.exercicioId, periodId: entry.periodoId })
    onClose()
    navigate(`/relatorios?tipo=diario&inicio=${entry.data}&fim=${entry.data}`, { state: { notice: `Lançamento ${entry.numero} confirmado.` } })
  }
  const send = async (operation: Operation) => {
    sessionStorage.setItem(storageKey, JSON.stringify(operation))
    try {
      await finish(await http.request<Entry>(`${base}/operacoes-lancamento/${operation.id}`, { method: 'POST', body: operation.dados }))
    } catch (error) {
      if (error instanceof WriteOutcomeUnknown) setSaved(operation)
      else if (!saved) sessionStorage.removeItem(storageKey)
      throw error
    }
  }
  return <Dialog title="Novo Lançamento" onClose={close} busy={command.pending}>
    <p>{company?.razaoSocial ?? 'Selecione uma empresa'}</p>
    {!company?.ativa ? <Alert>Selecione uma empresa ativa.</Alert> : <>
      {command.error != null && <ErrorState error={command.error} />}
      {saved ? <>
        <Alert tone="warning">Resultado a conferir. A resposta não chegou, mas este lançamento continua guardado neste navegador. Consulte o resultado ou reenvie: o lançamento não será duplicado. Você pode fechar e retomar este modal depois.</Alert>
        {/* O identificador técnico da operação segue no sessionStorage, na requisição e no atributo abaixo; não é texto para o usuário. */}
        <p data-operacao={saved.id}><DateValue value={saved.dados.data} /> · {saved.dados.historico}</p><BalanceSummary lines={saved.dados.partidas} />
        <form onSubmit={event => void command.run(event, async () => finish(await http.request<Entry>(`${base}/operacoes-lancamento/${saved.id}`)))}>
          <Button type="submit" disabled={command.pending || cooldown > 0}>Consultar resultado</Button>
        </form>
        <form onSubmit={event => void command.run(event, async () => send(saved))}>
          <Button type="submit" variant="secondary" disabled={command.pending || cooldown > 0}>Reenviar a mesma operação</Button>
        </form>
      </> : <>
        {plan.isPending && <Loading />}
        {plan.isError && <ErrorState error={plan.error} retry={() => void plan.refetch()} />}
        <Button variant="secondary" onClick={() => { setAdvanced(!advanced); setLines([]) }}>{advanced ? 'Lançamento simples' : 'Lançamento composto'}</Button>
        <form className="form" onChange={event => {
          setDirty(true)
          try { setLines(readLines(new FormData(event.currentTarget))) } catch { setLines([]) }
        }} onSubmit={event => void command.run(event, async data => {
          const partidas = readLines(data)
          const values = totals(partidas)
          if (values.debit !== values.credit || values.debit === 0n) throw new Error('Equilibre os débitos e créditos antes de confirmar.')
          await send({ id, dados: { data: readField(data, 'data'), historico: readField(data, 'historico'), partidas } })
        })}>
          <fieldset className="form clean-fieldset" disabled={command.pending}>
            <Input label="Data" name="data" type="date" min="1900-01-01" max="9999-12-31" value={date} onChange={e => setDate(e.target.value)} required />
            {!dateYear && <Alert>Exercício da data não cadastrado. Feche o modal e use Criar exercício no Contexto contábil.</Alert>}
            {dateYear?.status === 'ENCERRADO' && <Alert>O exercício da data está encerrado.</Alert>}
            <Input label="Histórico" name="historico" maxLength={500} required />
            {advanced ? rows.map((row, index) => <fieldset className="form" key={row}>
              <legend>Partida {index + 1}</legend>
              <AccountPicker accounts={accounts} name={`conta-${row}`} label={`Conta da partida ${index + 1}`} />
              <Select label={`Natureza da partida ${index + 1}`} name={`tipo-${row}`} defaultValue={index ? 'CREDITO' : 'DEBITO'}>
                <option value="DEBITO">Débito</option><option value="CREDITO">Crédito</option>
              </Select>
              <Input label={`Valor da partida ${index + 1} (R$)`} name={`valor-${row}`} inputMode="decimal" required />
              <Input label={`Histórico da partida ${index + 1} (opcional)`} name={`historico-${row}`} maxLength={500} />
              {rows.length > 2 && <Button variant="secondary" onClick={event => {
                const remaining = rows.filter(r => r !== row)
                const form = event.currentTarget.closest('form')!
                setRows(remaining)
                setDirty(true)
                try { setLines(readLines(new FormData(form), remaining)) } catch { setLines([]) }
              }}>Remover partida {index + 1}</Button>}
            </fieldset>) : <>
              <AccountPicker accounts={accounts} name="debito" label="Conta a debitar" />
              <AccountPicker accounts={accounts} name="credito" label="Conta a creditar" />
              <Input label="Valor (R$)" name="valor" inputMode="decimal" placeholder="0,00" required />
            </>}
            {advanced && rows.length < 200 && <Button variant="secondary" onClick={() => { setRows([...rows, Math.max(...rows) + 1]); setLines([]) }}>Adicionar partida</Button>}
            <BalanceSummary lines={lines} />
            <p className="hint">Exercício e competência são identificados pela data. Para quantidades e lotes, utilize Estoque.</p>
            <Button type="submit" disabled={cooldown > 0 || !balanced || dateYear?.status !== 'ABERTO'}>Confirmar lançamento</Button>
          </fieldset>
        </form>
      </>}
    </>}
    <Button variant="secondary" disabled={command.pending} onClick={close}>{saved ? 'Fechar e conferir depois' : 'Cancelar'}</Button>
  </Dialog>
}
