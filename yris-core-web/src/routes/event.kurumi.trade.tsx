import { createFileRoute, useNavigate } from '@tanstack/react-router'
import { useTranslation } from 'react-i18next'
import { KurumiTrade } from './-event-kurumi/trade/KurumiTrade'
import {
  decodeRecord,
  tradeSearchSchema,
} from './-event-kurumi/trade/trade-result'
import { useKurumiHead } from './-event-kurumi/use-kurumi-head'

/**
 * 쿠루미 게임 1 「청산이냐 개부자냐」(`/event/kurumi/trade`) — FX 거래 시뮬레이터. 인트로 다음에 인물(쿠루미·
 * 모치코·메부키·야스코)을 고르고, 시드·통화쌍·레버리지·특수 능력은 그 인물을
 * 따른다(`-event-kurumi/trade/trade-characters.ts`). 기획 정본은 `temp/urgent-1028/event-v4/PLAN.md` 「게임 1」과
 * `temp/kurumi-trade/DESIGN.md`(인물 고르기), 엔진은 `-event-kurumi/trade/trade-engine.ts`.
 *
 * 친구가 공유한 결과는 `?r=<결과>.<레버리지>.<초>.<최고 잔고>.<칭호>`로 온다(무한 모드는 결과 기호 앞에 `e`,
 * 쿠루미 아닌 인물은 여섯째 조각에 인물 키). 깨진 값은 조용히 무시하고 인트로를 그린다. 「나도 도전」은 그 쿼리를
 * 걷는다(주소 교체 — 뒤로 가기가 친구 결과로 돌아가지 않게).
 */
export const Route = createFileRoute('/event/kurumi/trade')({
  validateSearch: tradeSearchSchema,
  component: KurumiTradePage,
})

function KurumiTradePage() {
  const { t } = useTranslation()
  const navigate = useNavigate({ from: Route.fullPath })
  const { r } = Route.useSearch()
  const friend = r === undefined ? undefined : (decodeRecord(r) ?? undefined)
  useKurumiHead(t('event.kurumi.trade.title'))

  function handleFriendResultClear() {
    void navigate({
      search: (previous) => ({ ...previous, r: undefined }),
      replace: true,
    })
  }

  return <KurumiTrade friend={friend} onTryMine={handleFriendResultClear} />
}
