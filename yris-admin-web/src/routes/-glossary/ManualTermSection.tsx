import { useState } from 'react'
import { useMutation, useQuery } from '@tanstack/react-query'
import {
  manualTermListQueryOptions,
  registerManualTerm,
  withdrawManualTerm,
} from '@/api/glossary'
import { AreaError } from '@/components/AreaError'
import { useConfirm } from '@/components/confirm/use-confirm'
import type { ManualTerm } from '@/schemas/glossary'
import {
  DANGER_BUTTON,
  OUTLINE_BUTTON,
  SOLID_BUTTON,
  TEXT_INPUT,
} from './controls'
import {
  GLOSSARY_MESSAGES,
  describeWriteFailure,
  formatWithdrawStamp,
} from './messages'
import { useGlossaryRefresh } from './use-glossary-refresh'

const SECTION_TITLE = '비인물 수기 사전'

/**
 * 수기 사전 영역 — 등재·교정·철회가 **즉시 반영**이다.
 *
 * 등재 표와 따로 조회한다. 한쪽이 실패해도 다른 쪽은 살아 있어야 하고(영역 격리), 행 축도
 * 다르다 — 이쪽 유일성은 작품과 정규화 표면의 조합이다.
 *
 * 철회는 **목록 행의 영어 표면을 그대로** 보낸다. 사람이 다시 입력하면 계약이 못 찾는 값이 갈
 * 수 있다.
 */
export function ManualTermSection({ animeId }: { animeId: string }) {
  const { data, isPending, isError, refetch } = useQuery(
    manualTermListQueryOptions(animeId),
  )
  const refresh = useGlossaryRefresh(animeId)
  const confirm = useConfirm()
  const [surfaceEn, setSurfaceEn] = useState('')
  const [displayKo, setDisplayKo] = useState('')
  const [notice, setNotice] = useState<string | null>(null)

  const register = useMutation({
    mutationFn: (input: { surfaceEn: string; displayKo: string }) =>
      registerManualTerm(animeId, input.surfaceEn, input.displayKo),
    onSuccess: () => {
      setNotice(GLOSSARY_MESSAGES.manualRegistered)
      setSurfaceEn('')
      setDisplayKo('')
      refresh()
    },
  })

  const withdraw = useMutation({
    mutationFn: (surface: string) => withdrawManualTerm(animeId, surface),
    onSuccess: () => {
      setNotice(GLOSSARY_MESSAGES.manualWithdrawn)
      refresh()
    },
    onError: (error) => {
      if (describeWriteFailure(error).stale) refresh()
    },
  })

  const failure = register.error
    ? describeWriteFailure(register.error)
    : withdraw.error
      ? describeWriteFailure(withdraw.error)
      : null
  const isFormBlank = surfaceEn.trim() === '' || displayKo.trim() === ''

  async function handleWithdraw(term: ManualTerm) {
    const answer = await confirm({
      title: `「${term.surfaceEn}」 등재를 철회할까요?`,
      description:
        '행은 남고 철회 표시만 붙습니다. 같은 표면을 다시 등재하는 것이 곧 해제입니다.',
      destructive: true,
    })
    if (answer) withdraw.mutate(term.surfaceEn)
  }

  return (
    <section
      aria-label={SECTION_TITLE}
      className="border-border bg-surface flex flex-col rounded-lg border"
    >
      <div className="flex flex-col gap-2 px-[22px] pt-5 pb-4">
        <div className="flex items-center gap-2">
          <h2 className="text-primary text-[17px] font-bold">
            {SECTION_TITLE}
          </h2>
          <span className="bg-muted text-secondary rounded-full px-[10px] py-[3px] text-[11px]">
            {GLOSSARY_MESSAGES.manualSectionBadge}
          </span>
        </div>
        <p className="text-secondary text-[13px]">
          {GLOSSARY_MESSAGES.manualSectionDescription}
        </p>

        <div className="flex flex-wrap items-end gap-3 pt-2">
          <label className="flex flex-col gap-1 text-[12px]">
            <span className="text-secondary">영어 표기</span>
            <input
              className={`${TEXT_INPUT} w-[220px]`}
              value={surfaceEn}
              onChange={(event) => setSurfaceEn(event.target.value)}
            />
          </label>
          <label className="flex flex-col gap-1 text-[12px]">
            <span className="text-secondary">한국어 표기</span>
            <input
              className={`${TEXT_INPUT} w-[220px]`}
              value={displayKo}
              onChange={(event) => setDisplayKo(event.target.value)}
            />
          </label>
          <button
            type="button"
            className={SOLID_BUTTON}
            disabled={isFormBlank || register.isPending}
            onClick={() => register.mutate({ surfaceEn, displayKo })}
          >
            등재 · 교정
          </button>
          <p className="text-secondary text-[11.5px]">
            {GLOSSARY_MESSAGES.manualFormHint}
          </p>
        </div>

        {notice && (
          <p role="status" className="text-primary text-[12px] font-bold">
            {notice}
          </p>
        )}
        {failure && (
          <p
            role="alert"
            className="text-brand-coral flex items-center gap-3 text-[12px]"
          >
            {failure.message}
            {failure.retryable && (
              <button
                type="button"
                className={OUTLINE_BUTTON}
                onClick={() => {
                  if (register.error) {
                    register.mutate({ surfaceEn, displayKo })
                  } else if (withdraw.variables !== undefined) {
                    withdraw.mutate(withdraw.variables)
                  }
                }}
              >
                {GLOSSARY_MESSAGES.retry}
              </button>
            )}
          </p>
        )}
      </div>

      {isPending && (
        <p className="text-secondary px-[22px] pb-5 text-[13px]">
          {GLOSSARY_MESSAGES.loading}
        </p>
      )}

      {isError && (
        <div className="px-[22px] pb-5">
          <AreaError
            area={SECTION_TITLE}
            onRetry={() => {
              void refetch()
            }}
          />
        </div>
      )}

      {data &&
        (data.items.length === 0 ? (
          <p
            role="status"
            className="border-border text-secondary border-t py-10 text-center text-[13px]"
          >
            {GLOSSARY_MESSAGES.emptyManualTerms}
          </p>
        ) : (
          <table
            aria-label="수기 사전 목록"
            className="w-full table-fixed border-collapse"
          >
            <thead>
              <tr className="bg-muted border-border text-secondary border-t text-left text-[11px]">
                <th
                  scope="col"
                  className="w-[200px] py-[9px] pr-[14px] pl-[22px] font-medium"
                >
                  영어 표기
                </th>
                <th scope="col" className="px-[14px] py-[9px] font-medium">
                  한국어 표기
                </th>
                <th
                  scope="col"
                  className="w-[120px] px-[14px] py-[9px] font-medium"
                >
                  등록자
                </th>
                <th
                  scope="col"
                  className="w-[180px] px-[14px] py-[9px] font-medium"
                >
                  마지막 교정
                </th>
                <th
                  scope="col"
                  className="w-[240px] px-[14px] py-[9px] font-medium"
                >
                  상태
                </th>
                <th
                  scope="col"
                  className="w-[120px] px-[14px] py-[9px] font-medium"
                />
              </tr>
            </thead>
            <tbody>
              {data.items.map((term) => (
                <tr
                  key={term.surfaceKey}
                  className="border-border border-t align-top"
                >
                  <td className="text-primary py-[13px] pr-[14px] pl-[22px] text-[13px] font-bold">
                    {term.surfaceEn}
                  </td>
                  <td className="text-primary px-[14px] py-[13px] text-[13px]">
                    {term.displayKo}
                  </td>
                  <td className="text-secondary px-[14px] py-[13px] text-[12px]">
                    {term.actorName ?? '알 수 없음'}
                  </td>
                  <td className="text-secondary px-[14px] py-[13px] text-[12px]">
                    {term.updatedAt}
                  </td>
                  <td className="px-[14px] py-[13px] text-[12px]">
                    {term.isWithdrawn ? (
                      <div className="flex flex-col gap-1">
                        <span className="text-brand-coral font-bold">
                          철회됨
                        </span>
                        <span className="text-secondary text-[11.5px]">
                          {formatWithdrawStamp(term)}
                        </span>
                      </div>
                    ) : (
                      <span className="text-secondary">유효</span>
                    )}
                  </td>
                  <td className="px-[14px] py-[13px] text-right">
                    {term.isWithdrawn ? (
                      <button
                        type="button"
                        className={OUTLINE_BUTTON}
                        onClick={() => {
                          setSurfaceEn(term.surfaceEn)
                          setDisplayKo(term.displayKo)
                        }}
                      >
                        재등재
                      </button>
                    ) : (
                      <button
                        type="button"
                        className={DANGER_BUTTON}
                        disabled={withdraw.isPending}
                        onClick={() => void handleWithdraw(term)}
                        aria-label={`${term.surfaceEn} 철회`}
                      >
                        철회
                      </button>
                    )}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        ))}
    </section>
  )
}
