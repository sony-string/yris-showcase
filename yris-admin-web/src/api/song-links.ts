import { queryOptions } from '@tanstack/react-query'
import { apiRequest, apiSend } from '@/lib/fetch-client'
import { songLinkListSchema } from '@/schemas/song-links'

/**
 * 삽입곡 링크 탭 조회 1종·쓰기 6종.
 *
 * **목록에 좁히기 파라미터가 없다.** 서버가 곡 전량(등록 실패 항목 포함)을 내리고 필터·검색·잔량
 * 계수는 화면이 한다 — 필터를 바꿔도 네트워크가 돌지 않는다(ARCH §6 LD-2).
 *
 * **폴링도 낙관적 업데이트도 두지 않는다.** 곡 층은 계약이 거부할 수 있는 즉시 쓰기이고 링크
 * 층은 애초에 즉시 반영이 아니라, 화면이 앞질러 그리면 어드민이 「반영됐다」로 읽는다(ARCH §3).
 * 성공하면 그 작품의 목록을 무효화해 다시 읽는다.
 */

export function fetchSongLinkList(animeId: string) {
  return apiRequest(`/v1/anime/${animeId}/songs`, {
    schema: songLinkListSchema,
  })
}

export function songLinkListQueryOptions(animeId: string) {
  return queryOptions({
    queryKey: ['anime', animeId, 'song-links'] as const,
    queryFn: () => fetchSongLinkList(animeId),
  })
}

/**
 * 곡 등재·교정·직접 등록 — **즉시 반영**이다(SD-11 곡 층).
 *
 * 계약이 (작품, 곡명) upsert라 등록 실패 항목 수정·기존 곡 교정·직접 등록이 같은 호출이다.
 * 회차 범위의 형태는 보내기 전에 검증하지 않는다 — 최종 검증은 계약 SQL이고 그 거부 문면이
 * 409 `contract-rejected`로 돌아온다(ARCH §6 LD-4).
 */
export function saveSong(
  animeId: string,
  song: { title: string; artist: string; kind: string; episodeRange: string },
) {
  return apiSend(`/v1/anime/${animeId}/songs`, {
    method: 'PUT',
    body: {
      title: song.title.trim(),
      artist: song.artist.trim(),
      kind: song.kind,
      episodeRange: song.episodeRange.trim(),
    },
  })
}

/** 후보 승인 — **즉시 반영이 아니라 명령 적재**다. 가이드 반영은 다음 증분 잡 소화 후다. */
export function approveSongLink(animeId: string, linkId: string) {
  return apiSend(`/v1/anime/${animeId}/songs/links/${linkId}/approve`, {
    method: 'POST',
  })
}

/** 후보 반려 — 사유를 묻지 않는다(SD-5). */
export function rejectSongLink(animeId: string, linkId: string) {
  return apiSend(`/v1/anime/${animeId}/songs/links/${linkId}/reject`, {
    method: 'POST',
  })
}

/**
 * 수기 URL 등록 — 명령 적재다. 자리(곡×플랫폼)를 경로가 지목한다.
 *
 * 곡 키는 콜론을 품는데 콜론은 경로 세그먼트가 허용하는 문자다. 그럼에도 인코딩하는 것은
 * 정규화가 놓친 슬래시가 섞인 키가 서면 경로가 통째로 갈리기 때문이다(SPEC-FDH-141-api §3).
 */
export function registerManualSongLink(
  animeId: string,
  songKey: string,
  platform: string,
  url: string,
) {
  return apiSend(
    `/v1/anime/${animeId}/songs/${encodeURIComponent(songKey)}/links/${platform}`,
    { method: 'PUT', body: { url: url.trim() } },
  )
}

/**
 * 수동 재확인 기록 — **즉시 반영**이다(FR-12). 빈 바디다 — 재설정 일수는 서버가 링크의
 * 플랫폼으로 정하므로 화면이 보낼 필드가 없다(SPEC §2, 계약 개정 0163).
 */
export function recordSongLinkVerification(animeId: string, linkId: string) {
  return apiSend(`/v1/anime/${animeId}/songs/links/${linkId}/verification`, {
    method: 'POST',
  })
}

/** 미소화 판정 회수 — 그 자리의 미소화 명령 **전량**이 대상이라 명령 번호를 보내지 않는다. */
export function cancelSlotJudgments(
  animeId: string,
  songKey: string,
  platform: string,
) {
  return apiSend(
    `/v1/anime/${animeId}/songs/${encodeURIComponent(songKey)}/links/${platform}/commands`,
    { method: 'DELETE' },
  )
}
