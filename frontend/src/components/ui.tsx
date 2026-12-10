import { useEffect, useId, useLayoutEffect, useRef, useState } from 'react'
import type { ButtonHTMLAttributes, InputHTMLAttributes, ReactNode, Ref, SelectHTMLAttributes } from 'react'
import { AlertCircle, CircleCheck, Building2, ChevronDown, Eye, EyeOff, LoaderCircle } from 'lucide-react'
import { Link } from 'react-router'
import { ApiError } from '../lib/http'

export function Logo({ surface = 'light' }: { surface?: 'light' | 'dark' }) {
  return <span className={`brand-logo brand-logo--${surface}`} role="img" aria-label="SysFati — Sistema Contábil">Sys<span>Fati</span></span>
}

export function Button({ variant = 'primary', type = 'button', className = '', ...props }:
  ButtonHTMLAttributes<HTMLButtonElement> & { variant?: 'primary' | 'secondary' | 'danger' | 'icon' }) {
  return <button type={type} className={`button button--${variant} ${className}`} {...props} />
}

export function ActionLink({ to, children, secondary = false }: { to: string; children: ReactNode; secondary?: boolean }) {
  return <Link className={`button button--${secondary ? 'secondary' : 'primary'}`} to={to}>{children}</Link>
}

export function Field({ label, hint, error, children }: {
  label: string; hint?: string; error?: string
  children: (props: { id: string; 'aria-describedby'?: string; 'aria-invalid'?: boolean }) => ReactNode
}) {
  const id = useId()
  const description = [hint && id + '-hint', error && id + '-error'].filter(Boolean).join(' ')
  return <div className="field">
    <label htmlFor={id}>{label}</label>
    {hint && <div className="hint" id={id + '-hint'}>{hint}</div>}
    {children({ id, 'aria-describedby': description || undefined, 'aria-invalid': error ? true : undefined })}
    {error && <div className="field-error" id={id + '-error'}>{error}</div>}
  </div>
}

export function Input({ label, hint, error, ...props }: InputHTMLAttributes<HTMLInputElement> & {
  label: string; hint?: string; error?: string
}) {
  return <Field label={label} hint={hint} error={error}>{access => <input {...props} {...access} />}</Field>
}

export function PasswordInput({ label, hint, error, ...props }: InputHTMLAttributes<HTMLInputElement> & {
  label: string; hint?: string; error?: string
}) {
  const [visible, setVisible] = useState(false)
  return <Field label={label} hint={hint} error={error}>{access => <div className="password">
    <input {...props} {...access} type={visible ? 'text' : 'password'} />
    <Button variant="icon" aria-label={visible ? 'Ocultar senha' : 'Mostrar senha'} aria-controls={access.id}
      onClick={() => setVisible(!visible)}>{visible ? <EyeOff aria-hidden /> : <Eye aria-hidden />}</Button>
  </div>}</Field>
}

export function Select({ label, hint, error, children, ...props }: SelectHTMLAttributes<HTMLSelectElement> & {
  label: string; hint?: string; error?: string
}) {
  return <Field label={label} hint={hint} error={error}>{access => <div className="select">
    <select {...props} {...access}>{children}</select><ChevronDown size={16} aria-hidden />
  </div>}</Field>
}

export function Alert({ children, tone = 'info', ref }: { children: ReactNode; tone?: 'info' | 'error' | 'success' | 'warning'; ref?: Ref<HTMLDivElement> }) {
  const Icon = tone === 'success' ? CircleCheck : AlertCircle
  return <div ref={ref} className={`alert alert--${tone}`} role={tone === 'error' ? 'alert' : 'status'}>
    <Icon size={18} aria-hidden /><div>{children}</div>
  </div>
}

export function ErrorState({ error, retry, message }: { error: unknown; retry?: () => void; message?: string }) {
  const api = error instanceof ApiError ? error : undefined
  const blocked = useCooldown(api?.retryAt)
  const ref = useRef<HTMLDivElement>(null)
  // Em modais com rolagem própria, a mensagem nova fica no topo e pode estar fora da área visível
  // (o clique em "Confirmar" rola o modal até o rodapé). Leva o modal até a mensagem a cada erro novo.
  useEffect(() => {
    const element = ref.current
    if (element?.closest('dialog')) element.scrollIntoView?.({ block: 'nearest' })
  }, [error])
  return <Alert tone="error" ref={ref}>
    {message ?? api?.message ?? 'Não foi possível concluir. Tente novamente.'}
    {blocked > 0 && <p>Aguarde {blocked} s antes de tentar novamente.</p>}
    {retry && <div className="error-action"><Button variant="secondary" onClick={retry} disabled={blocked > 0}>Tentar novamente</Button></div>}
  </Alert>
}

export function useCooldown(until?: number) {
  const [now, setNow] = useState(Date.now)
  useEffect(() => {
    if (!until || until <= Date.now()) return
    const id = window.setInterval(() => {
      const current = Date.now()
      setNow(current)
      if (current >= until) window.clearInterval(id)
    }, 250)
    return () => window.clearInterval(id)
  }, [until])
  return Math.max(0, Math.ceil(((until ?? now) - now) / 1000))
}

export function Loading({ label = 'Carregando…' }: { label?: string }) {
  return <p className="loading" role="status"><LoaderCircle size={18} aria-hidden />{label}</p>
}

export function EmptyState({ title, children }: { title: string; children?: ReactNode }) {
  return <section className="empty card"><Building2 aria-hidden size={26} /><h2>{title}</h2>{children}</section>
}

export function PageHeader({ title, description, action, parent }: {
  title: string; description?: string; action?: ReactNode; parent?: { to: string; label: string }
}) {
  return <header className="page-header">
    {parent && <nav className="breadcrumb" aria-label="Caminho da página"><Link to={parent.to}>{parent.label}</Link> <span aria-hidden>/</span> {title}</nav>}
    <div className="page-title"><div><h1>{title}</h1>{description && <p>{description}</p>}</div>{action}</div>
  </header>
}

export function Status({ active, yes = 'Ativa', no = 'Arquivada' }: { active: boolean; yes?: string; no?: string }) {
  return <span className={'status ' + (active ? 'status--active' : '')}>{active ? yes : no}</span>
}

export function Dialog({ title, children, onClose, busy = false, className, headerAction }: {
  title: string; children: ReactNode; onClose: () => void; busy?: boolean; className?: string; headerAction?: ReactNode
}) {
  const ref = useRef<HTMLDialogElement>(null)
  const titleId = useId()
  useLayoutEffect(() => {
    const opener = document.activeElement
    const element = ref.current
    element?.showModal()
    return () => {
      element?.close()
      if (opener instanceof HTMLElement && opener.isConnected) opener.focus()
    }
  }, [])
  return <dialog ref={ref} className={className} aria-labelledby={titleId} onCancel={event => {
    event.preventDefault()
    if (!busy) onClose()
  }}><div className="dialog-heading"><h2 id={titleId}>{title}</h2>{headerAction}</div>{children}</dialog>
}

const NUMERIC_HEADER = /^(Débitos?|Créditos?|Valor|Saldo (anterior|final|acumulado|devedor|credor).*|Entrada \/ saída.*)$/

export function DataTable({ headers, children, label }: { headers: string[]; children: ReactNode; label: string }) {
  const frame = useRef<HTMLDivElement>(null)
  const table = useRef<HTMLTableElement>(null)
  const hintId = useId()
  const [scrollable, setScrollable] = useState(false)
  useEffect(() => {
    const viewport = frame.current
    const content = table.current
    if (!viewport || !content || typeof ResizeObserver === 'undefined') return
    const observer = new ResizeObserver(() => setScrollable(viewport.scrollWidth > viewport.clientWidth))
    observer.observe(viewport)
    observer.observe(content)
    return () => observer.disconnect()
  }, [])
  return <div className="table-block">
    {scrollable && <p className="hint table-hint" id={hintId}>Deslize a tabela ou use as setas para ver mais colunas.</p>}
    <div className="table-frame" ref={frame} tabIndex={scrollable ? 0 : undefined} role="region" aria-label={label}
      aria-describedby={scrollable ? hintId : undefined}>
      <table ref={table}><thead><tr>{headers.map(header => <th key={header} scope="col" className={NUMERIC_HEADER.test(header) ? 'numeric-head' : undefined}>{header}</th>)}</tr></thead><tbody>{children}</tbody></table>
    </div>
  </div>
}

export function Pagination({ page, next, onChange }: { page: number; next: boolean; onChange: (page: number) => void }) {
  return <nav className="pagination" aria-label="Paginação">
    <Button variant="secondary" disabled={page === 0} onClick={() => onChange(page - 1)}>Anterior</Button>
    <span>Página {page + 1}</span>
    <Button variant="secondary" disabled={!next} onClick={() => onChange(page + 1)}>Próxima</Button>
  </nav>
}
