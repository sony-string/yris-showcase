import { useLayoutEffect, useRef } from 'react'
import { useQuery } from '@tanstack/react-query'
import { useTranslation } from 'react-i18next'
import { Button } from '@astryxdesign/core/Button'
import { participationsQueryOptions } from '@/api/cowatch-rooms'
import { useCreateRoomFlow } from '@/hooks/use-create-room-flow'
import { useCreateRoomForm } from '@/hooks/use-create-room-form'
import { useExtensionProbe } from '@/hooks/use-extension-probe'
import { clearCreateDraft } from '@/lib/cowatch-create-draft'
import { useAuthStore } from '@/stores/auth-store'
import { CowatchModalFrame } from './CowatchModalFrame'
import { CreateRoomDone } from './CreateRoomDone'
import { CreateRoomFields } from './CreateRoomFields'
import { ModalBanner } from './ModalBanner'
import { SECONDARY_SURFACE } from './modal-styles'

/** 만들기 버튼 줄 — 높이 44, 17 Medium, 옆 여백 16. */
/** 비활성은 시안 버튼 규칙대로 불투명도 40%다(Astryx 기본은 50%). */
const FOOTER_BUTTON =
  'h-11 rounded-md px-4 text-lg font-medium disabled:opacity-40'

const BANNER_KEYS = {
  limit: 'cowatch.create.limit',
  retry: 'cowatch.error.retryLater',
  animeUnavailable: 'cowatch.create.animeUnavailable',
} as const

interface CreateRoomModalProps {
  /** 모달 자리를 닫는다(주소 정리). 입력값을 지울지는 이 모달이 정한다. */
  onClose: () => void
}

/**
 * 방 만들기 모달 — 입력, 방장 방 수 미리 확인(상한 안내), 완료 화면.
 *
 * 뜰 때 확장 확인·참여 목록 조회·입력값 복원을 한 번씩 한다. 참여 목록은 뜰 때마다 새로 받고, 그
 * 응답에서 내가 방장인 방이 보이면 만들기를 막는다(조회가 실패하면 확인 없이 진행한다). X·Esc·취소로
 * 닫으면 입력값을 지우고, 브라우저 뒤로 가기로 닫히면 남긴다.
 *
 * 회원이 아니어도 열린다 — 참여 목록은 받지 않고(방장 방 수는 로그인 뒤에 본다), 「방 만들기」는 입력이 덜
 * 끝나도 눌려 로그인 창을 먼저 띄운다(`useCreateRoomFlow`). 로그인 창은 이 모달 위에 뜨고, 닫으면 모달이 남는다.
 */
export function CreateRoomModal({ onClose }: CreateRoomModalProps) {
  const { t } = useTranslation()
  const probe = useExtensionProbe()
  const form = useCreateRoomForm()
  const flow = useCreateRoomFlow(form, probe.awaitResult)
  const isMember = useAuthStore((state) => state.accessToken !== null)
  const participations = useQuery({
    ...participationsQueryOptions(),
    enabled: isMember,
  })
  const bannerRef = useRef<HTMLDivElement>(null)

  const isHostAlready =
    isMember &&
    participations.isFetchedAfterMount &&
    participations.data?.items.some((room) => room.me?.isHost === true) === true
  const banner = isHostAlready ? 'limit' : flow.banner
  // 회원이 아니면 누르는 것이 곧 로그인이다 — 입력이 덜 끝나도 막지 않는다.
  const canSubmit =
    (form.isComplete || !isMember) && !flow.isPending && banner !== 'limit'

  // 요청 중 「방 만들기」가 비활성이 되며 포커스를 잃는다 — 요청이 안내로 끝나면 포커스를 그 안내로
  // 옮긴다. 뜨자마자 보이는 상한 안내는 요청 결과가 아니라 포커스를 가져가지 않는다. 빠진 작품처럼
  // 칸이 포커스를 가져가는 실패는 그 칸이 이긴다 — 같은 렌더에 겹쳐도 칸의 effect가 뒤에 돌도록
  // layout effect로 먼저 옮긴다.
  useLayoutEffect(() => {
    if (flow.banner !== null) bannerRef.current?.focus()
  }, [flow.banner])

  function handleClose() {
    clearCreateDraft()
    onClose()
  }

  if (flow.created !== null) {
    return (
      <CowatchModalFrame
        title={t('cowatch.create.done.title')}
        onClose={handleClose}
      >
        <CreateRoomDone
          room={flow.created}
          isEntering={flow.isPending}
          onEnter={() => void flow.enter()}
          onClose={handleClose}
        />
      </CowatchModalFrame>
    )
  }

  return (
    <CowatchModalFrame title={t('cowatch.create.title')} onClose={handleClose}>
      {banner !== null && (
        <ModalBanner message={t(BANNER_KEYS[banner])} bannerRef={bannerRef} />
      )}
      <form
        noValidate
        className="flex flex-col gap-5"
        onSubmit={(event) => {
          event.preventDefault()
          if (canSubmit) void flow.submit()
        }}
      >
        <CreateRoomFields
          form={form}
          isTitleRejected={flow.isTitleRejected}
          onTitleEdit={flow.clearTitleRejected}
          isDisabled={flow.isPending}
        />
        <div className="flex justify-end gap-2">
          <Button
            type="button"
            variant="secondary"
            label={t('cowatch.create.cancel')}
            className={`${FOOTER_BUTTON} ${SECONDARY_SURFACE}`}
            onClick={handleClose}
          />
          <Button
            type="submit"
            variant="primary"
            label={t('cowatch.create.submit')}
            className={FOOTER_BUTTON}
            isDisabled={!canSubmit}
            isLoading={flow.isPending}
          />
        </div>
      </form>
    </CowatchModalFrame>
  )
}
