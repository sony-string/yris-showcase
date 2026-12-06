package com.yris.admin.publish.dto.interdomain.query;

/**
 * 게시 축 조회의 두 축 — 경계와 언어.
 *
 * <p>둘 다 <strong>문자열</strong>로 나른다. 형식·어휘 판정을 service가 지기 때문이고, 프레임워크에 맡기면 그 실패가 오류 카탈로그의 슬러그를 잃는다.
 * 경계가 문자열인 데에는 이유가 하나 더 있다 — 어긋남의 종류에 따라 답이 갈린다: 정수가 아니면 400이고, 정수인데 적재 범위 밖이면 404다(SPEC §4 케이스
 * 15·16).
 *
 * @param animeId 대상 작품
 * @param boundary 경계 회차. {@code null}이면 적재된 최대 회차를 쓴다
 * @param lang 표와 업로드 목록을 좁힐 언어. {@code null}이면 {@code ko}다 — 지표와 격리 안내는 이 값과 무관하게 양 언어 합산이다
 */
public record PublishAxisQuery(long animeId, String boundary, String lang) {}
