package com.yris.admin.anime.dto.api.external.response;

/**
 * 등록·갱신 응답.
 *
 * <p>{@code registrationPersisted}가 이 응답의 본체다 — {@code false}면 <strong>작품 레코드는 생겼는데 등록 설정이 실리지
 * 않은</strong> 상태이고, 화면은 그것을 미완성 등록으로 그리고 재시도 경로({@code PUT …/registration})를 준다(PRD NFR-2 · ARCH §6
 * D-2). 부분 실패를 200 안에 표현하는 것이 이 스토리의 방침이다: 첫 커밋을 되돌리지 않기 때문이다.
 *
 * <p>성공은 전부 200이다(`backend/api.md` — 생성도 201로 세분하지 않고 만들어진 식별자를 바디에 싣는다).
 */
public record AnimeRegistrationResponse(Long animeId, boolean registrationPersisted) {}
