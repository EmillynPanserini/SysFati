const numberFields = new Set(['numero', 'numeroLancamento', 'numeroContabil'])

// Consome strings completas para que conteúdo de históricos nunca seja interpretado como chave.
const tokens = /"(?:[^"\\]|\\[\s\S])*"(?:\s*:\s*(-?(?:0|[1-9]\d*))(?=\s*[,}]))?/g

export function parseApiJson(text: string): unknown {
  return JSON.parse(text.replace(tokens, (token: string, integer?: string) => {
    if (integer === undefined) return token
    const end = token.lastIndexOf('"')
    const key: string = JSON.parse(token.slice(0, end + 1))
    return numberFields.has(key) ? token.slice(0, -integer.length) + JSON.stringify(integer) : token
  }))
}
