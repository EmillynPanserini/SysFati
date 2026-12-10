import { useEffect } from 'react'
import { useNavigate } from 'react-router'
import { useNewEntry } from './entry-context'

export function OpenEntryRoute() {
  const open = useNewEntry()
  const navigate = useNavigate()
  useEffect(() => { open(); void navigate('/relatorios?tipo=diario', { replace: true }) }, [open, navigate])
  return null
}
