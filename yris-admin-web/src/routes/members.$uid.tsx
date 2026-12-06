import { useState } from 'react'
import { Link, createFileRoute, notFound } from '@tanstack/react-router'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Banner } from '@astryxdesign/core'
import { changeMemberNickname, memberDetailQueryOptions } from '@/api/members'
import { AreaError } from '@/components/AreaError'
import { useConfirm } from '@/components/confirm/use-confirm'
import type {
  MemberDetail,
  NicknameChangeRequest,
  NicknameChangeResult,
} from '@/schemas/members'
import { MemberInfoCard } from './-members/MemberInfoCard'
import { NicknameChangePanel } from './-members/NicknameChangePanel'
import type { FormNotice } from './-members/NicknameChangePanel'
import { NicknameHistory } from './-members/NicknameHistory'
import {
  MEMBER_MESSAGES,
  classifyLoadError,
  classifySaveError,
  codeText,
  confirmDescription,
  detailTitle,
  nicknameWithCode,
  terminalMessage,
} from './-members/messages'
import type { MemberTerminal } from './-members/messages'
import { BUTTON, CARD } from './-members/ui'

/** 회원 식별번호 꼴 — 8-4-4-4-12 16진수, 대소문자 무관. */
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

/**
 * 회원 상세 — 회원 정보 · 닉네임 변경 기록 · 닉네임 바꾸기(SPEC-FDH-294-admin-fe §2 상세~저장 실패).
 *
 * 로더를 두지 않는다. 상세 GET 한 번이 열람 기록 한 행이라(ARCH §4) 미리 받기·캐시 표시·자동
 * 재조회를 모두 막고, 진입마다 이 화면이 정확히 한 번 부른다(§3.3).
 */
export const Route = createFileRoute('/members/$uid')({
  // 형식이 틀린 주소는 서버에 묻지 않는다 — 존재하지 않는 페이지다.
  beforeLoad: ({ params }) => {
    if (!UUID.test(params.uid)) throw notFound()
  },
  component: MemberDetailRoute,
})

function MemberDetailRoute() {
  const { uid } = Route.useParams()
  // 다른 회원으로 바로 옮겨 가도 폼·안내가 따라오지 않게 회원마다 새로 세운다.
  return <MemberDetailPage key={uid} uid={uid} />
}

function MemberDetailPage({ uid }: { uid: string }) {
  const queryClient = useQueryClient()
  const confirm = useConfirm()
  const detailOptions = memberDetailQueryOptions(uid)
  const detail = useQuery(detailOptions)

  // 폼 열림과 입력값은 페이지가 든다 — 상세 영역이 로딩·오류로 바뀌어도 남는다(§3.3).
  const [isFormOpen, setIsFormOpen] = useState(false)
  const [nickname, setNickname] = useState('')
  const [reason, setReason] = useState('')
  const [notice, setNotice] = useState<FormNotice | null>(null)
  const [fieldError, setFieldError] = useState<string | null>(null)
  const [saved, setSaved] = useState<NicknameChangeResult | null>(null)
  const [saveTerminal, setSaveTerminal] = useState<MemberTerminal | null>(null)

  const save = useMutation({
    mutationFn: (body: NicknameChangeRequest) =>
      changeMemberNickname(uid, body),
    onSuccess: (result) => {
      setSaved(result)
      closeForm()
      // 「불러오는 중」을 거쳐 서버 값으로 다시 그린다 — 낙관적 표시는 없다(ARCH §3).
      void queryClient.resetQueries({ queryKey: detailOptions.queryKey })
      // 목록의 그 행은 이제 낡았다. 접두가 달라 상세 키는 건드리지 않는다.
      void queryClient.invalidateQueries({ queryKey: ['members'] })
    },
    onError: (error) => {
      const failure = classifySaveError(error)
      if (failure.place === 'terminal') {
        // 저장 404 뒤에는 상세를 다시 받지 않는다 — 영역 전체를 그 안내로 바꾼다(§5).
        setSaveTerminal(failure.terminal)
      } else if (failure.place === 'field') {
        setFieldError(failure.message)
      } else {
        setNotice({ message: failure.message, reload: failure.reload })
      }
    },
  })

  function closeForm() {
    setIsFormOpen(false)
    setNickname('')
    setReason('')
    setNotice(null)
    setFieldError(null)
  }

  function handleOpen() {
    setSaved(null)
    setIsFormOpen(true)
  }

  function handleNicknameChange(value: string) {
    setNickname(value)
    // 칸을 고치면 그 칸의 서버 오류 문구는 낡았다.
    setFieldError(null)
  }

  async function handleSave(current: MemberDetail) {
    // 확인창에 보인 값이 곧 기대값이다 — 그사이 바뀌었으면 서버가 409로 막는다(LD-3).
    const expectedNickname = current.nickname
    const expectedNicknameCode = current.nicknameCode
    const confirmed = await confirm({
      title: MEMBER_MESSAGES.confirmTitle,
      description: confirmDescription(
        expectedNickname,
        expectedNicknameCode,
        nickname,
      ),
      cancelLabel: MEMBER_MESSAGES.cancel,
      confirmLabel: MEMBER_MESSAGES.confirmChange,
    })
    if (!confirmed) return
    setNotice(null)
    setFieldError(null)
    setSaved(null)
    save.mutate({
      nickname,
      reason: reason.trim(),
      expectedNickname,
      expectedNicknameCode,
    })
  }

  /** 「다시 불러오기」·「다시 시도」 — 지금 값을 둔 채 1회 다시 받고, 받았으면 폼 위 안내를 지운다. */
  async function reloadDetail() {
    const result = await detail.refetch()
    if (result.status === 'success') setNotice(null)
  }

  const loadFailure = detail.isError
    ? classifyLoadError(detail.error, 'detail')
    : null
  const terminal =
    saveTerminal ??
    (loadFailure?.kind === 'terminal' ? loadFailure.terminal : null)
  // 조회가 실패했으면 들고 있던 값도 그리지 않는다 — 머리는 「회원 상세」로 돌아간다.
  const shown = terminal === null && !detail.isError ? detail.data : undefined
  const title = detailTitle(shown?.nickname ?? null)

  return (
    <section className="flex flex-col gap-6">
      <header className="flex flex-col gap-1.5">
        {/* 목록으로 돌아가는 길은 링크다. 목록은 주소가 아니라 검색 스토어의 조건을 보인다(§3.1). */}
        <p className="text-secondary text-[12px]">
          <Link
            to="/members"
            // 접두 일치로 두면 상세에서도 「현재 페이지」로 읽힌다 — 빵부스러기는 지나온 자리다.
            activeOptions={{ exact: true }}
            className="hover:underline hover:underline-offset-4"
          >
            {MEMBER_MESSAGES.listTitle}
          </Link>
          {' › '}
          <span className="text-primary font-bold">{title}</span>
        </p>
        <h1 className="text-primary text-[26px] leading-[34px] font-bold">
          {shown === undefined ? (
            title
          ) : (
            <>
              {shown.nickname}{' '}
              <span className="text-secondary/70 font-medium">
                {codeText(shown.nicknameCode)}
              </span>
            </>
          )}
        </h1>
        {terminal === null && (
          <p className="text-secondary text-[13px]">
            {MEMBER_MESSAGES.detailSubtitle}
          </p>
        )}
      </header>

      {/* 성공 배너는 상세 영역 밖에 둔다 — 상세를 다시 받는 동안에도 남는다(§3.5). */}
      {saved !== null && terminal === null && (
        <Banner
          status="success"
          title={MEMBER_MESSAGES.savedTitle}
          description={nicknameWithCode(saved.nickname, saved.nicknameCode)}
        />
      )}

      {terminal !== null ? (
        <div
          role="status"
          className={`${CARD} items-center gap-4 px-6 py-14 text-center`}
        >
          <p className="text-primary text-[16px] font-bold">
            {terminalMessage(terminal)}
          </p>
          <Link to="/members" className={BUTTON.outline}>
            {MEMBER_MESSAGES.backToList}
          </Link>
        </div>
      ) : loadFailure !== null ? (
        <div className={CARD}>
          <AreaError
            area={MEMBER_MESSAGES.detailArea}
            message={
              loadFailure.kind === 'retry'
                ? loadFailure.message
                : MEMBER_MESSAGES.detailFailed
            }
            onRetry={() => void reloadDetail()}
          />
        </div>
      ) : shown === undefined ? (
        <p className="text-secondary py-16 text-center text-[13px]">
          {MEMBER_MESSAGES.loading}
        </p>
      ) : (
        <div className="flex flex-col gap-6 xl:flex-row xl:items-start">
          {/* 읽는 카드는 왼쪽, 바꾸는 조작은 오른쪽 열 하나에 둔다(시안 294.2A). */}
          <div className="flex min-w-0 flex-1 flex-col gap-6">
            <MemberInfoCard detail={shown} />
            <NicknameHistory detail={shown} />
          </div>
          <div className="w-full shrink-0 xl:w-[352px]">
            <NicknameChangePanel
              detail={shown}
              isOpen={isFormOpen}
              nickname={nickname}
              reason={reason}
              notice={notice}
              fieldError={fieldError}
              isSaving={save.isPending}
              isReloading={detail.isFetching}
              onOpen={handleOpen}
              onCancel={closeForm}
              onNicknameChange={handleNicknameChange}
              onReasonChange={setReason}
              onSave={() => void handleSave(shown)}
              onReload={() => void reloadDetail()}
            />
          </div>
        </div>
      )}
    </section>
  )
}
