package com.yris.core.guide.dto.api.external.response;

/**
 * 회차 항목 — {@code title}은 요청 언어 해소 결과(null 가능 — D-22 노출 예외 범위는 번호·제목·통산 번호뿐). {@code
 * absoluteNumber}는 시즌과 무관하게 작품 전체에서 센 회차 번호다 — 같은 회차 번호의 다른 표기라 새 정보가 아니다(SPEC-FDH-12-core-api §3).
 *
 * <p>{@code episodeId}는 회차 ID({@code episode.id})다. 같이보기 작품 조회가 주는 「이은 우리 회차 ID」와 같은 값이라, 익스텐션이
 * 같이보기 회차에서 가이드 회차를 찾는 데 쓴다(SPEC-ext-chatbot-episode-id · ARCH-ext-chatbot LD-1).
 *
 * <p>{@code displayEpisodeNumber}는 사용자에게 적는 회차 번호다 — {@code episodeNumber - 1 + 시즌 시작 번호}(0 이상).
 * 표기에만 쓰고 주소·진행도 같은 식별에는 {@code episodeNumber}를 쓴다(SPEC-FDH-371-api · ARCH-FDH-371 §1).
 */
public record EpisodeListItemResponse(
    int episodeNumber,
    String title,
    int absoluteNumber,
    long episodeId,
    int displayEpisodeNumber) {}
