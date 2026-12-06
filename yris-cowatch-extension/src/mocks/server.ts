import { setupServer } from 'msw/node'
import { handlers } from '@/mocks/handlers'

/** Node(Vitest)용 MSW 서버 — `src/test/setup.ts`가 켜고 끈다. */
export const server = setupServer(...handlers)
