/* eslint-disable react-refresh/only-export-components -- Provider와 그 훅을 한 파일에 둔다(realtime/react.tsx와 같은 방식). */
import {
  createContext,
  use,
  useEffect,
  useState,
  useSyncExternalStore,
  type ReactNode,
} from 'react'
import { useAccount } from '@/lib/cowatch/use-account'
import { apiFetch } from '@/lib/cowatch/api-fetch'
import {
  createBlockHttp,
  createBlockStore,
  type BlockState,
  type BlockStore,
} from '@/lib/cowatch/chat/block'

/**
 * 패널 하나의 차단 목록(SPEC-FDH-243-block-ui §3.4). 방 화면보다 위에 둬 방을 옮겨도 목록이 남는다.
 * 패널이 열려 있는 동안 살고, 로그인 계정이 바뀌면 새로 만들며, 로그인이 아니면 없다.
 */

const BlockStoreContext = createContext<BlockStore | null>(null)

function SignedInBlockStore({ children }: { children: ReactNode }) {
  const [store] = useState(() => createBlockStore(createBlockHttp(apiFetch)))
  useEffect(() => {
    store.start()
    return () => store.dispose()
  }, [store])
  return <BlockStoreContext value={store}>{children}</BlockStoreContext>
}

export function BlockStoreProvider({ children }: { children: ReactNode }) {
  const { state, uid } = useAccount()
  if (state !== 'signed-in' || !uid) return children
  return <SignedInBlockStore key={uid}>{children}</SignedInBlockStore>
}

/** 지금 차단 목록. 로그인 전·Provider 밖이면 null. */
export function useBlockStore(): BlockStore | null {
  return use(BlockStoreContext)
}

const noStore = () => () => undefined

/** 차단 목록 상태가 바뀌거나 차단이 성공하면 다시 그린다. 목록이 없으면 `ready`로 본다. */
export function useBlockState(store: BlockStore | null): {
  state: BlockState
  version: number
} {
  const version = useSyncExternalStore(
    store ? store.onChange : noStore,
    store ? store.version : () => 0,
  )
  return { state: store ? store.state() : 'ready', version }
}
