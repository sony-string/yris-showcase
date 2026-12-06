import { setupServer } from 'msw/node'
import { handlers } from './handlers'

/** Node(Vitest)에서 네트워크를 가로채는 서버. */
export const server = setupServer(...handlers)
