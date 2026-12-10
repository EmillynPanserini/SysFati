import { useState } from 'react'
import { Alert, Button, Dialog, ErrorState, Input, Select, useCooldown } from '../../components/ui'
import { readField, useCommand } from '../../hooks/use-command'
import { encodeExcel, saveExcel, type ExcelFile } from '../../lib/excel'
import { WriteOutcomeUnknown } from '../../lib/http'
import { accountLabel } from './model'
import { useAccounting } from './queries'
import type { Account } from './types'

export function PlanEditor({ companyId, accounts, active }: { companyId: string; accounts: Account[]; active: boolean }) {
  const { http, base, invalidate } = useAccounting(companyId)
  const command = useCommand()
  const cooldown = useCooldown(command.retryAt)
  const [edit, setEdit] = useState<Account | 'new'>()
  const [success, setSuccess] = useState('')
  const uncertain = command.error instanceof WriteOutcomeUnknown
  return <section className="card form-card">
    <div className="actions">
      {active && <Button onClick={() => { setSuccess(''); setEdit('new') }}>Cadastrar conta</Button>}
      <form onSubmit={event => void command.run(event, async () => saveExcel(await http.request<ExcelFile>(base + '/plano-contas/excel')))}>
        <Button type="submit" variant="secondary" disabled={command.pending || cooldown > 0}>Exportar Excel</Button>
      </form>
    </div>
    {active && <>
      <Select label="Editar conta" value={typeof edit === 'object' ? edit.id : ''} onChange={event => setEdit(accounts.find(a => a.id === event.target.value))}>
        <option value="">Selecione uma conta</option>
        {accounts.map(a => <option key={a.id} value={a.id}>{accountLabel(a)}</option>)}
      </Select>
      <form className="form" onSubmit={event => void command.run(event, async data => {
        if (uncertain) return
        const file = data.get('arquivo')
        if (!(file instanceof File)) throw new Error('Selecione uma planilha.')
        const arquivo = await encodeExcel(file)
        await http.request(base + '/plano-contas/importacao', { method: 'POST', body: { arquivo } })
        setSuccess('Plano importado. Todas as linhas foram validadas e salvas juntas.')
        void invalidate()
      })}>
        <Input label="Importar plano Excel" name="arquivo" type="file" accept=".xlsx" required />
        <p className="hint">Use a planilha exportada. Códigos existentes atualizam descrição e situação; novos códigos herdam a classificação da conta indicada em referência. Todas as células devem ser texto; ativa: true ou false.</p>
        <Button type="submit" variant="secondary" disabled={command.pending || cooldown > 0 || uncertain}>Importar Excel</Button>
      </form>
    </>}
    {command.error != null && <ErrorState error={command.error} />}
    {uncertain && <Alert tone="warning">A gravação pode ter ocorrido. Atualize o plano antes de continuar.</Alert>}
    {success && <Alert tone="success">{success}</Alert>}
    {edit && <Dialog title={edit === 'new' ? 'Cadastrar conta' : 'Editar conta'} onClose={() => { if (!command.pending) setEdit(undefined) }} busy={command.pending}>
      {command.error != null && <ErrorState error={command.error} />}
      <form className="form" onSubmit={event => void command.run(event, async data => {
        if (uncertain) return
        const codigo = readField(data, 'codigo')
        if (edit === 'new' && accounts.some(a => a.codigo === codigo)) throw new Error('Código já cadastrado. Use Editar conta.')
        await http.request(base + '/plano-contas/contas', { method: 'POST', body: {
          codigo, descricao: readField(data, 'descricao'), referencia: readField(data, 'referencia'), ativa: readField(data, 'ativa') === 'true',
          classificacaoDFC: readField(data, 'classificacaoDFC') || null,
        } })
        setEdit(undefined)
        setSuccess('Conta salva.')
        void invalidate()
      })}>
        <fieldset className="form clean-fieldset" disabled={command.pending || uncertain}>
          <Input label="Código" name="codigo" defaultValue={edit === 'new' ? '' : edit.codigo} readOnly={edit !== 'new'} maxLength={30} required />
          <Input label="Descrição" name="descricao" defaultValue={edit === 'new' ? '' : edit.descricao} maxLength={200} required />
          {edit === 'new' && <Select label="Conta de referência" name="referencia" required>
            <option value="">Selecione a classificação de referência</option>
            {accounts.filter(a => a.ativa && a.contaPaiId).map(a => <option key={a.id} value={a.codigo}>{accountLabel(a)}</option>)}
          </Select>}
          <p className="hint">A classificação e o grupo são preservados para manter a coerência dos livros e relatórios.</p>
          <Select label="Classificação na DFC" name="classificacaoDFC" defaultValue={edit === 'new' ? '' : edit.classificacaoDFC ?? ''}>
            <option value="">Manter / herdar da referência</option>
            <option value="CAIXA">Caixa e equivalentes</option><option value="OPERACIONAL">Operacional</option>
            <option value="INVESTIMENTO">Investimento</option><option value="FINANCIAMENTO">Financiamento</option>
          </Select>
          <Select label="Situação" name="ativa" defaultValue={edit === 'new' || edit.ativa ? 'true' : 'false'}><option value="true">Ativa</option><option value="false">Inativa</option></Select>
          <Button type="submit" disabled={cooldown > 0}>Salvar conta</Button>
        </fieldset>
        <Button variant="secondary" disabled={command.pending} onClick={() => setEdit(undefined)}>Cancelar</Button>
      </form>
    </Dialog>}
  </section>
}
