import { useEffect, useRef, useState } from 'react'
import { useNavigate, useRouterState } from '@tanstack/react-router'
import { useMutation, useQueryClient } from '@tanstack/react-query'
import { updateChatSettings } from '@/api/cowatch-chat-settings'
import { createRoom, type CreateRoomInput } from '@/api/cowatch-rooms'
import { track } from '@/lib/analytics'
import { isApiError } from '@/lib/api-client'
import { clearCreateDraft } from '@/lib/cowatch-create-draft'
import {
  handOffRoom,
  probeForRoom,
  type ProbeResult,
} from '@/lib/cowatch-extension'
import { CREATE_MODAL_PATH } from '@/hooks/use-open-create-modal'
import {
  installReasonFor,
  installRoute,
  unsupportedRoute,
  type HandoffSubject,
} from '@/lib/cowatch-handoff-routes'
import { gaLinkProvider, roomOtt, type OttProvider } from '@/lib/cowatch-ott'
import { saveLoginReturn } from '@/lib/login-return'
import { pickLobbySearch } from '@/routes/-cowatch-lobby-search'
import { ERROR_TYPES } from '@/schemas/problem-detail'
import type { CowatchTitleDetail, RoomSnapshot } from '@/schemas/cowatch'
import type { CreateRoomForm } from '@/hooks/use-create-room-form'
import { useAuthModalStore } from '@/stores/auth-modal-store'
import { useAuthStore } from '@/stores/auth-store'

/** 만들기 모달 알림 줄 — 상한·다시 시도·작품이나 회차를 쓸 수 없음. */
export type CreateBanner = 'limit' | 'retry' | 'animeUnavailable'

/**
 * 방 만들기 흐름 — 확장 확인 결과 판정, 생성 요청, 오류 → 화면, 완료 뒤 「방 입장하기」.
 *
 * 생성 뒤 처리는 `mutate` 호출 쪽 콜백에 둔다. 응답 전에 모달이 닫히면 완료 화면이 뜨지 않는다.
 * 확장이 없거나 PC 크롬 계열이 아니면 요청하지 않고 안내 화면으로 가며, 입력값은 남긴다(설치하고 돌아와
 * 이어 한다).
 *
 * 회원이 아니면 「방 만들기」가 확장 확인보다 먼저 로그인 창을 이 모달 위에 띄운다 — 입력값은 이미 같은 탭에
 * 보관돼 있고(비밀번호 제외), 로그인하면 만들기 모달 주소로 돌아와 입력값을 되살린다. 창을 닫으면 모달이 남는다.
 *
 * 「입장 알림」을 끈 채 만들면 만든 방에 끔을 한 번 저장한다 — 기다리지 않고, 실패해도 알리지 않는다(방은 켠
 * 채로 남고 방장이 방 안에서 끈다, SPEC-FDH-237-join-ui §2).
 */
export function useCreateRoomFlow(
  form: CreateRoomForm,
  awaitProbe: () => Promise<ProbeResult>,
) {
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const search = useRouterState({ select: (state) => state.location.search })
  const [isPending, setIsPending] = useState(false)
  const [banner, setBanner] = useState<CreateBanner | null>(null)
  const [isTitleRejected, setIsTitleRejected] = useState(false)
  const [created, setCreated] = useState<RoomSnapshot | null>(null)
  const isMounted = useRef(true)
  // 비밀번호는 mutation 변수에 싣지 않는다 — 변수는 mutation 캐시에 남아 개발 도구에 평문으로 보인다.
  const joinCode = useRef<string | undefined>(undefined)
  const { mutate } = useMutation({
    mutationFn: (input: Omit<CreateRoomInput, 'joinCode'>) =>
      createRoom({ ...input, joinCode: joinCode.current }),
    gcTime: 0,
    onSettled: () => {
      joinCode.current = undefined
    },
  })

  useEffect(() => {
    isMounted.current = true
    return () => {
      isMounted.current = false
    }
  }, [])

  /**
   * 확장 판정 — 넘길 수 없으면 안내 화면으로 보내고 false. 방 OTT 기준으로 본다 — TVING 방이면 규약 3 미만,
   * 쿠팡플레이 방이면 규약 4 미만 확장을 「업데이트」(`ott=tving`·`ott=coupang-play`)로 보낸다(LD-17).
   */
  async function ensureExtension(
    subject: HandoffSubject,
    provider: OttProvider | null,
  ): Promise<boolean> {
    const probe = probeForRoom(await awaitProbe(), provider)
    if (!isMounted.current) return false
    if (probe === 'unsupported') {
      void navigate(unsupportedRoute(subject))
      return false
    }
    if (probe !== 'ready') {
      void navigate(installRoute(subject, installReasonFor(probe), provider))
      return false
    }
    return true
  }

  function applyError(error: unknown) {
    const type = isApiError(error) ? error.type : null
    switch (type) {
      case ERROR_TYPES.roomTitleRejected:
        setIsTitleRejected(true)
        return
      case ERROR_TYPES.hostRoomLimitReached:
        setBanner('limit')
        return
      case ERROR_TYPES.animeNotSupported:
      case ERROR_TYPES.episodeRangeInvalid:
        setBanner('animeUnavailable')
        void form.detail.refetch()
        return
      default:
        // 401은 래퍼가 세션을 비운다 — 모달은 회원이 아닌 채 남고, 다시 누르면 로그인 창이 뜬다. 그 밖은 다시 시도.
        setBanner('retry')
    }
  }

  async function submit() {
    if (isPending) return
    if (useAuthStore.getState().accessToken === null) {
      saveLoginReturn(CREATE_MODAL_PATH)
      // 비번방이면 돌아와서 비밀번호만 다시 넣는다는 문장이 붙는 창이다(비밀번호는 보관하지 않는다).
      const context =
        form.form.visibility === 'PRIVATE'
          ? 'cowatchCreatePrivate'
          : 'cowatchCreate'
      useAuthModalStore.getState().open({ context, entry: 'cowatch' })
      return
    }
    const input = form.toInput()
    if (input === null) return
    setIsPending(true)
    setBanner(null)
    setIsTitleRejected(false)
    if (!(await ensureExtension({ creating: true }, input.provider))) {
      if (isMounted.current) setIsPending(false)
      return
    }
    const { joinCode: code, ...withoutCode } = input
    joinCode.current = code
    const { joinNotice } = form.form
    mutate(withoutCode, {
      onSuccess: (room) => {
        if (!joinNotice)
          updateChatSettings(room.roomId, false).catch(() => undefined)
        track('cowatch_room_create', {
          cowatch_title_id: room.anime.cowatchTitleId,
          anime_id: room.anime.animeId ?? undefined,
          visibility: room.visibility === 'PRIVATE' ? 'private' : 'public',
          episode_count: countEpisodesInRange(
            form.detail.data,
            input.startCowatchEpisodeId,
            input.endCowatchEpisodeId,
          ),
          link_provider: gaLinkProvider(roomOtt(room.provider)),
        })
        setIsPending(false)
        clearCreateDraft()
        void queryClient.invalidateQueries({ queryKey: ['cowatch-rooms'] })
        setCreated(room)
      },
      onError: (error) => {
        setIsPending(false)
        applyError(error)
      },
    })
  }

  /** 완료 화면의 「방 입장하기」 — 입장 요청 없이 넘기고 방 주소 모달로 교체 이동한다. */
  async function enter() {
    if (created === null || isPending) return
    setIsPending(true)
    const ok = await ensureExtension(
      { roomId: created.roomId },
      roomOtt(created.provider),
    )
    if (!ok) {
      if (isMounted.current) setIsPending(false)
      return
    }
    const ottUrl = created.sync?.ott?.url ?? null
    const outcome = handOffRoom(created.roomId, ottUrl)
    void navigate({
      to: '/cowatch/rooms/$roomId',
      params: { roomId: created.roomId },
      search: pickLobbySearch(search),
      state: { cowatchJoin: { roomId: created.roomId, outcome, ottUrl } },
      replace: true,
      resetScroll: false,
    })
  }

  return {
    isPending,
    banner,
    isTitleRejected,
    clearTitleRejected: () => setIsTitleRejected(false),
    created,
    submit,
    enter,
  }
}

/**
 * 방에 담긴 회차 수 — 작품 상세의 시즌·회차 순서에서 시작부터 끝까지 센다(시즌을 걸쳐도 된다).
 * 상세가 없거나 두 회차를 찾지 못하면 0이다.
 */
function countEpisodesInRange(
  detail: CowatchTitleDetail | undefined,
  startId: number,
  endId: number,
): number {
  const ordered =
    detail?.seasons.flatMap((season) =>
      season.episodes.map((episode) => episode.cowatchEpisodeId),
    ) ?? []
  const start = ordered.indexOf(startId)
  const end = ordered.indexOf(endId)
  return start === -1 || end === -1 || end < start ? 0 : end - start + 1
}
