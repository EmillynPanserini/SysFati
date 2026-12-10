import { QueryClient } from '@tanstack/react-query'
import { ApiError } from '../lib/http'

export function createQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: {
        staleTime: 15_000,
        retry: (failures, error) => failures === 0 && error instanceof ApiError
          && (error.status === 0 || error.status >= 500) && !error.retryAt,
      },
      mutations: { retry: false },
    },
  })
}
