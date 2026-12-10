import { useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { ApiError } from '../lib/http'

export function useCommand() {
  const locked = useRef(false)
  const [pending, setPending] = useState(false)
  const [error, setError] = useState<unknown>()
  const [fields, setFields] = useState<Record<string, string>>({})
  const retryAt = error instanceof ApiError ? error.retryAt : undefined

  async function run(event: FormEvent<HTMLFormElement>, action: (values: FormData) => Promise<void>) {
    event.preventDefault()
    if (locked.current || (retryAt && retryAt > Date.now())) return
    const form = event.currentTarget
    const values = new FormData(form)
    locked.current = true
    setPending(true)
    setError(undefined)
    setFields({})
    try {
      await action(values)
    } catch (failure) {
      if (failure instanceof ApiError) {
        setFields(Object.fromEntries(failure.fields.map(item => [item.field, item.message])))
      }
      setError(failure)
    } finally {
      locked.current = false
      setPending(false)
    }
  }

  return { run, pending, error, fields, retryAt }
}

export function readField(data: FormData, field: string) {
  const value = data.get(field)
  return typeof value === 'string' ? value : ''
}
