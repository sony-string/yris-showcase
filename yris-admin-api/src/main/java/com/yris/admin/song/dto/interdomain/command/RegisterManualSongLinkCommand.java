package com.yris.admin.song.dto.interdomain.command;

/**
 * 수기 URL 등록 — 명령 적재다. 자리(곡×플랫폼)를 값으로 지목하고 주소를 교정값으로 싣는다.
 *
 * @param animeId 대상 작품
 * @param songKey 자리의 곡 축 — 화면이 링크 행에서 받은 값을 그대로 되돌려 보낸다
 * @param platform 자리의 플랫폼 축({@code youtube}·{@code spotify})
 * @param url 사람이 찾은 재생 페이지 주소 — 식별자 추출은 소화기 소유라 가공 없이 나른다
 * @param actorName 판정자 — 인증 컨텍스트에서 온다
 */
public record RegisterManualSongLinkCommand(
    long animeId, String songKey, String platform, String url, String actorName) {}
