import type { Ref } from 'react'

interface ModalBannerProps {
  message: string
  bannerRef?: Ref<HTMLDivElement>
}

/**
 * 모달 안 알림 줄 — 상한·일반 실패·시도 초과. 뜨는 순간 스크린리더가 읽는다(`role="alert"`).
 * 포커스를 받을 수 있게 둔다 — 시도 초과는 입력란을 막기 전에, 입장·방 만들기 요청이 안내로 끝나면
 * 비활성이 됐던 버튼이 놓친 포커스를 이리로 옮긴다.
 */
export function ModalBanner({ message, bannerRef }: ModalBannerProps) {
  return (
    <div
      ref={bannerRef}
      role="alert"
      tabIndex={-1}
      className="bg-brand-coral-soft text-brand-coral rounded-md px-3.5 py-3 text-[13px] font-medium outline-none"
    >
      {message}
    </div>
  )
}
