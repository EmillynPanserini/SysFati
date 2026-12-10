import { ApiError } from './http'

export async function readPdf(response: Response) {
  if (response.headers.get('Content-Type')?.split(';')[0]?.trim().toLowerCase() !== 'application/pdf') {
    throw new ApiError(502, {}, undefined, 'O serviço não devolveu um PDF.')
  }
  const blob = await response.blob()
  if (await blob.slice(0, 5).text() !== '%PDF-') {
    throw new ApiError(502, {}, undefined, 'O documento recebido não é um PDF válido.')
  }
  const disposition = response.headers.get('Content-Disposition') ?? ''
  const match = /(?:^|;)\s*filename=(?:"([^"]+)"|([^;]+))/i.exec(disposition)
  const supplied = (match?.[1] ?? match?.[2] ?? '').trim()
  const filename = /^[a-z0-9_-]+\.pdf$/i.test(supplied) ? supplied : 'sysfati-relatorio.pdf'
  return { blob, filename }
}

export function savePdf({ blob, filename }: Awaited<ReturnType<typeof readPdf>>) {
  const url = URL.createObjectURL(blob)
  try {
    const link = document.createElement('a')
    link.href = url
    link.download = filename
    link.click()
  } finally {
    window.setTimeout(() => URL.revokeObjectURL(url), 1000)
  }
}
