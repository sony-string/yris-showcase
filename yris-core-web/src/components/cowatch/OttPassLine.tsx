import { useTranslation } from 'react-i18next'
import type { OttProvider } from '@/lib/cowatch-ott'

/** 방 OTT마다 이용권 안내 문구 키 — 넷플릭스 방은 줄이 없다. */
const PASS_LINE_KEY = {
  NETFLIX: null,
  TVING: 'cowatch.room.tvingPass',
  COUPANG_PLAY: 'cowatch.room.coupangPlayPass',
} as const satisfies Record<OttProvider, string | null>

/**
 * 방 OTT 이용권 안내 한 줄(SPEC-FDH-409-web §3.7, SD-4) — TVING 방은 「이 방은 TVING 이용권이 있어야 끝까지 볼 수
 * 있어요」, 쿠팡플레이 방은 쿠팡 계정 로그인·와우 멤버십 안내(cowatch-extension#66). 입장 전 창(4a 안내 줄 아래·3a
 * 비밀번호 칸 위)과 인계 완료 창(3e)에 둔다. 넷플릭스 방·모르는 OTT는 그리지 않는다.
 */
export function OttPassLine({ provider }: { provider: OttProvider | null }) {
  const { t } = useTranslation()

  const key = provider === null ? null : PASS_LINE_KEY[provider]
  if (key === null) return null
  return <p className="text-secondary text-sm">{t(key)}</p>
}
