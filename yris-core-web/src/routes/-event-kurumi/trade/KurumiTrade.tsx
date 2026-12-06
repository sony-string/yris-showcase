import { useMemo, useRef, useState } from 'react'
import { useMediaQuery } from '@astryxdesign/core/hooks'
import { useEventNoticeSnackbar } from '../../-event/use-event-notice-snackbar'
import type { TradeCharacter } from './trade-characters'
import type { Leverage, TradeMode } from './trade-engine'
import { recordOf, type TradeRecord } from './trade-result'
import { TradeBoard } from './TradeBoard'
import { TradeCharacterPick } from './TradeCharacterPick'
import { TradeFriendResult } from './TradeFriendResult'
import { TradeIntro } from './TradeIntro'
import { TradeLeveragePick } from './TradeLeveragePick'
import { TradeResult } from './TradeResult'
import { useTradeGame } from './use-trade-game'

type Screen = 'intro' | 'character' | 'leverage' | 'board'

interface KurumiTradeProps {
  /** 친구가 공유한 결과(`?r=`) — 있으면 게임 대신 친구 결과를 먼저 보인다. */
  friend: TradeRecord | undefined
  onTryMine: () => void
}

/**
 * 「청산이냐 개부자냐」 — 인트로 → 인물 고르기 → 레버리지·모드 고르기 → 거래 → 결과. 한 단계 한 화면이고 버튼으로만
 * 넘어간다. 진행은 화면 상태일 뿐 주소에 싣지 않는다(새로 고치면 인트로). 결과는 공유 주소(`?r=`)로만 남는다. 훈수
 * 댓글은 인트로와 결과 화면 아래에 붙어 있어 다른 화면으로 가지 않는다. 고른 인물·모드는 「다시 도전」해도 남는다
 * (같은 인물의 레버리지 화면으로 돌아간다).
 */
export function KurumiTrade({ friend, onTryMine }: KurumiTradeProps) {
  const [screen, setScreen] = useState<Screen>('intro')
  const [character, setCharacter] = useState<TradeCharacter>('kurumi')
  const [mode, setMode] = useState<TradeMode>('classic')
  // 처음 그릴 때는 초점을 옮기지 않는다 — 버튼으로 화면을 넘긴 뒤부터 새 화면 제목으로 옮긴다.
  const [hasInteracted, setHasInteracted] = useState(false)
  const trade = useTradeGame()
  const isReducedMotion = useMediaQuery('(prefers-reduced-motion: reduce)')
  const record = useMemo(
    () => (trade.isOver && trade.game !== null ? recordOf(trade.game) : null),
    [trade.isOver, trade.game],
  )
  const startButtonRef = useRef<HTMLButtonElement>(null)
  // 설문 공지(#237) — 친구 결과·내 결과·인트로는 바로 띄우고, 인물·레버리지 고르기와 거래 판(창 맨 아래가
  // 매수·매도 손가락 자리다)에서는 숨김.
  useEventNoticeSnackbar(
    friend !== undefined || record !== null
      ? 'result'
      : screen === 'intro'
        ? 'cover'
        : 'playing',
    startButtonRef,
  )

  function moveTo(next: Screen) {
    setHasInteracted(true)
    setScreen(next)
  }

  function handleStartClick() {
    moveTo('character')
  }

  function handleCharacterPick(picked: TradeCharacter) {
    setCharacter(picked)
    moveTo('leverage')
  }

  function handleCharacterChangeClick() {
    moveTo('character')
  }

  function handleLeveragePick(leverage: Leverage) {
    trade.start(leverage, mode, character)
    moveTo('board')
  }

  function handleRetryClick() {
    trade.reset()
    moveTo('leverage')
  }

  function handleTryMineClick() {
    moveTo('intro')
    onTryMine()
  }

  if (friend !== undefined) {
    return <TradeFriendResult record={friend} onTryMine={handleTryMineClick} />
  }
  if (record !== null) {
    return <TradeResult record={record} onRetry={handleRetryClick} />
  }
  if (screen === 'board' && trade.game !== null) {
    return (
      <TradeBoard
        game={trade.game}
        isReducedMotion={isReducedMotion}
        onOpen={trade.open}
        onClose={trade.close}
        onAverage={trade.average}
        onHide={trade.hide}
        onRetire={trade.retire}
      />
    )
  }
  if (screen === 'leverage') {
    return (
      <TradeLeveragePick
        character={character}
        mode={mode}
        shouldFocus={hasInteracted}
        onModeChange={setMode}
        onPick={handleLeveragePick}
        onCharacterChange={handleCharacterChangeClick}
      />
    )
  }
  if (screen === 'character') {
    return (
      <TradeCharacterPick
        shouldFocus={hasInteracted}
        onPick={handleCharacterPick}
      />
    )
  }
  return (
    <TradeIntro
      shouldFocus={hasInteracted}
      startButtonRef={startButtonRef}
      onStart={handleStartClick}
    />
  )
}
