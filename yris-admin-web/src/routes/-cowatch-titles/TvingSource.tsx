import { useState } from 'react'
import type { FormEvent } from 'react'
import type { CowatchTitle } from '@/schemas/cowatch-titles'
import {
  attachedTvingTitles,
  episodeCode,
  episodeTitle,
  tvingStartDefault,
} from './display'
import { TVING_MESSAGES, describeFailure, versionLabel } from './messages'
import { BUTTON, Banner, Pill, TABLE, TableCard } from './ui'
import type { NetflixExtension } from './use-netflix-extension'
import type { TitleWrites } from './use-title-writes'
import type { TvingPreviewState, TvingVersion } from './use-tving-preview'

/** 시작 회차 칸의 「앞 작품 다음」 값(빈 값 = null). */
const AFTER_PREVIOUS = ''

const INPUT =
  'border-border bg-surface text-primary placeholder:text-secondary/70 min-w-0 rounded-[10px] border px-[14px] py-[11px] text-[12px] disabled:bg-muted/50 disabled:cursor-not-allowed'

interface TvingSourceProps {
  title: CowatchTitle
  preview: TvingPreviewState
  writes: TitleWrites
  extension: NetflixExtension
}

/**
 * ② TVING 탭의 찾기(SPEC-FDH-409-admin §3.11 TVING 탭 상태 · Figma 409.A2A·A2B) — 검색칸 → 검색 결과(제목·
 * 코드 줄) → 하나 고르면 묶음 작품 목록(묶음 순, 체크 순서 번호) · 판 · 작품마다 시작 회차 → 「미리보기」.
 * 이미 붙은 작품은 「붙음」으로 꺼 둔다. 확장이 준비되지 않으면 검색·미리보기를 끈다.
 */
export function TvingSource({
  title,
  preview,
  writes,
  extension,
}: TvingSourceProps) {
  const [keyword, setKeyword] = useState('')
  const isReady = extension.isReady
  const { search, bundle } = preview
  const attached = attachedTvingTitles(title)
  const attachedIds = new Set(attached.map((row) => row.titleId))
  // 붙은 작품이 있으면 그 판으로 잠근다(SD-13).
  const lockedVersion = (attached[0]?.version ?? null) as TvingVersion | null
  const version = lockedVersion ?? preview.version
  const isBusy = preview.preview.isPending || writes.isWriting

  function handleSearch(event: FormEvent<HTMLFormElement>) {
    event.preventDefault()
    if (!isReady) return
    preview.runSearch(keyword)
  }

  const startOf = (tvingTitleId: string, index: number) =>
    tvingTitleId in preview.starts
      ? preview.starts[tvingTitleId]
      : tvingStartDefault(title.episodes, index)

  function runPreview() {
    if (version === null || preview.checked.length === 0) return
    preview.preview.mutate({
      selections: preview.checked.map((tvingTitleId, index) => ({
        tvingTitleId,
        startCowatchEpisodeId: startOf(tvingTitleId, index),
      })),
      version,
    })
  }

  const progress = preview.progress
  const results = search.data

  return (
    <>
      <form onSubmit={handleSearch} className="flex items-center gap-2">
        <input
          type="text"
          aria-label={TVING_MESSAGES.searchLabel}
          placeholder={TVING_MESSAGES.searchPlaceholder}
          value={keyword}
          disabled={!isReady}
          onChange={(event) => setKeyword(event.target.value)}
          className={`${INPUT} flex-1`}
        />
        <button
          type="submit"
          className={BUTTON.dark}
          disabled={!isReady || search.isPending || keyword.trim() === ''}
        >
          {TVING_MESSAGES.search}
        </button>
      </form>

      {search.isPending && (
        <p role="status" className="text-secondary/70 text-[11px]">
          {TVING_MESSAGES.searchPlaceholder}…
        </p>
      )}
      {search.isError && (
        <Banner
          tone="error"
          role="alert"
          title={describeFailure(search.error)}
        />
      )}
      {results !== undefined &&
        bundle.data === undefined &&
        !bundle.isPending &&
        (results.length === 0 ? (
          <p role="status" className="text-secondary text-[12px]">
            {TVING_MESSAGES.searchEmpty}
          </p>
        ) : (
          <TableCard
            label={TVING_MESSAGES.searchResults}
            head={
              <>
                <p className="text-primary text-[12px] font-bold">
                  {TVING_MESSAGES.searchResults}
                </p>
                <Pill tone="gray">{String(results.length)}</Pill>
                <span className="text-secondary/70 ml-auto text-[10px]">
                  {TVING_MESSAGES.searchHint}
                </span>
              </>
            }
            foot={TVING_MESSAGES.searchFoot}
          >
            <table aria-label="TVING 검색 결과" className={TABLE.table}>
              <thead>
                <tr className={TABLE.headRow}>
                  <th scope="col" className={TABLE.th}>
                    작품 제목
                  </th>
                  <th scope="col" className={TABLE.th}>
                    작품 코드
                  </th>
                  <th scope="col" className={TABLE.th}>
                    <span className="sr-only">고르기</span>
                  </th>
                </tr>
              </thead>
              <tbody>
                {results.map((item) => (
                  <tr key={item.tvingTitleId} className={TABLE.row}>
                    <td className={`${TABLE.td} font-bold`}>{item.title}</td>
                    <td className={`${TABLE.td} text-secondary`}>
                      {item.tvingTitleId}
                    </td>
                    <td className={TABLE.td}>
                      <button
                        type="button"
                        aria-label={`${item.tvingTitleId} 고르기`}
                        className={BUTTON.small}
                        disabled={!isReady || bundle.isPending}
                        onClick={() => preview.pick(item.tvingTitleId)}
                      >
                        {TVING_MESSAGES.pick}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </TableCard>
        ))}

      {bundle.isPending && (
        <p role="status" className="text-secondary/70 text-[11px]">
          묶음을 받는 중
        </p>
      )}
      {bundle.isError && (
        <Banner
          tone="error"
          role="alert"
          title={describeFailure(bundle.error)}
        />
      )}
      {bundle.data !== undefined && (
        <>
          <TableCard
            label="TVING 묶음"
            head={
              <>
                <p className="text-primary text-[12px] font-bold">
                  {bundle.data.bundleCode === null
                    ? '묶음 없음'
                    : `묶음 ${bundle.data.bundleCode}`}
                </p>
                <Pill tone="gray">{`작품 ${bundle.data.titles.length}`}</Pill>
                <Pill tone="coral">{`고름 ${preview.checked.length}`}</Pill>
                <span className="text-secondary/70 ml-auto text-[10px]">
                  {TVING_MESSAGES.bundleHint}
                </span>
              </>
            }
            foot={TVING_MESSAGES.bundleFoot}
          >
            <table aria-label="TVING 묶음 작품" className={TABLE.table}>
              <thead>
                <tr className={TABLE.headRow}>
                  {[
                    '순서',
                    '작품 제목',
                    '작품 코드',
                    '시즌',
                    '회차 수',
                    '시작 회차',
                  ].map((label) => (
                    <th key={label} scope="col" className={TABLE.th}>
                      {label}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {bundle.data.titles.map((row) => {
                  const isAttached = attachedIds.has(row.tvingTitleId)
                  const order = preview.checked.indexOf(row.tvingTitleId)
                  const name = row.title ?? row.tvingTitleId
                  const start =
                    order < 0 ? undefined : startOf(row.tvingTitleId, order)
                  return (
                    <tr
                      key={row.tvingTitleId}
                      className={`${TABLE.row} ${isAttached ? 'bg-muted/40' : ''}`}
                    >
                      <td className={TABLE.td}>
                        {isAttached ? (
                          <Pill tone="gray">{TVING_MESSAGES.attachedChip}</Pill>
                        ) : (
                          <label className="flex items-center gap-1.5">
                            <input
                              type="checkbox"
                              aria-label={`${name} 고르기`}
                              checked={order >= 0}
                              disabled={isBusy}
                              onChange={() => preview.toggle(row.tvingTitleId)}
                            />
                            {order >= 0 && (
                              <span
                                aria-label={`${name} 순서`}
                                className="bg-accent text-on-accent inline-flex size-[18px] items-center justify-center rounded-[4px] text-[10px] font-bold"
                              >
                                {order + 1}
                              </span>
                            )}
                          </label>
                        )}
                      </td>
                      <td
                        className={`${TABLE.td} ${isAttached ? 'text-secondary' : 'font-bold'}`}
                      >
                        {row.title ?? '—'}
                      </td>
                      <td className={`${TABLE.td} text-secondary`}>
                        {row.tvingTitleId}
                      </td>
                      <td className={TABLE.td}>{row.seasonNo ?? '—'}</td>
                      <td className={TABLE.td}>{row.episodeCount ?? '—'}</td>
                      <td className={TABLE.td}>
                        {isAttached ? (
                          <span className="text-secondary/70 text-[10px]">
                            붙어 있음
                          </span>
                        ) : (
                          <select
                            aria-label={`${name} 시작 회차`}
                            disabled={order < 0 || isBusy}
                            value={
                              start === undefined || start === null
                                ? AFTER_PREVIOUS
                                : String(start)
                            }
                            onChange={(event) =>
                              preview.setStart(
                                row.tvingTitleId,
                                event.target.value === AFTER_PREVIOUS
                                  ? null
                                  : Number(event.target.value),
                              )
                            }
                            className="border-border bg-surface text-primary w-full max-w-[250px] rounded-[8px] border px-2 py-1.5 text-[11px] disabled:opacity-50"
                          >
                            <option value={AFTER_PREVIOUS}>
                              {order < 0 ? '—' : TVING_MESSAGES.afterPrevious}
                            </option>
                            {title.episodes.map((episode) => (
                              <option
                                key={episode.cowatchEpisodeId}
                                value={episode.cowatchEpisodeId}
                              >
                                {`${episodeCode(episode, false)} · ${episodeTitle(episode)}`}
                              </option>
                            ))}
                          </select>
                        )}
                      </td>
                    </tr>
                  )
                })}
              </tbody>
            </table>
          </TableCard>

          <div className="flex flex-wrap items-center gap-3 text-[11px]">
            <span className="text-primary font-bold">
              {TVING_MESSAGES.versionLabel}
            </span>
            <fieldset
              aria-label={TVING_MESSAGES.versionLabel}
              className="flex items-center gap-3"
            >
              {(['SUB', 'DUB'] as const).map((value) => (
                <label key={value} className="flex items-center gap-1.5">
                  <input
                    type="radio"
                    name="tving-version"
                    value={value}
                    checked={version === value}
                    disabled={lockedVersion !== null || isBusy}
                    onChange={() => preview.setVersion(value)}
                  />
                  {versionLabel(value)}
                </label>
              ))}
            </fieldset>
            <span className="text-secondary/70">
              {lockedVersion !== null
                ? `이 작품은 ${versionLabel(lockedVersion)}으로 붙어 있어요`
                : version === null
                  ? TVING_MESSAGES.versionRequired
                  : ''}
            </span>
            <span className="ml-auto flex items-center gap-2">
              {preview.preview.isPending && progress !== null && (
                <>
                  <span role="status" className="text-secondary/70">
                    {progress.done < progress.total
                      ? `${progress.done + 1}/${progress.total} 작품 모으는 중`
                      : '미리보기 받는 중'}
                  </span>
                  <button
                    type="button"
                    className={BUTTON.small}
                    onClick={preview.reset}
                  >
                    {TVING_MESSAGES.stop}
                  </button>
                </>
              )}
              <button
                type="button"
                className={BUTTON.dark}
                disabled={
                  !isReady ||
                  isBusy ||
                  version === null ||
                  preview.checked.length === 0
                }
                onClick={runPreview}
              >
                {TVING_MESSAGES.preview}
              </button>
            </span>
          </div>
        </>
      )}
    </>
  )
}
