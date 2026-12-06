package com.yris.cowatch.chat.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 실시간 채팅 배열에 담기는 메시지 한 건. 방마다 초당 수백 건이 수백 명에게 복제되므로 와이어 키를 한 글자로 줄이고 빈 값은 생략한다.
 *
 * @param messageId messageId — 키 {@code i}
 * @param userId 작성자 — 키 {@code u}
 * @param nickname 닉네임, 조회 실패 시 생략 — 키 {@code n}
 * @param nicknameCode 닉네임 식별 코드, 조회 실패 시 생략 — 키 {@code k}
 * @param text 본문 — 키 {@code b}
 * @param requestId 보낸 사람의 {@code x-request-id} — STOMP 헤더는 방송되지 않으므로 서버가 옮겨 싣는다. 키 {@code c}
 * @param moderation 처리 상태({@link ModerationStatus} 와이어 값), 통과면 생략 — 키 {@code f}
 * @param kind 메시지 종류({@link MessageKind} 와이어 값), 일반 채팅이면 생략 — 키 {@code t}. 입장 알림은 {@code b}·{@code
 *     c}·{@code f} 없이 싣는다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ChatWireElement(
    @JsonProperty("i") String messageId,
    @JsonProperty("u") String userId,
    @JsonProperty("n") String nickname,
    @JsonProperty("k") String nicknameCode,
    @JsonProperty("b") String text,
    @JsonProperty("c") String requestId,
    @JsonProperty("f") String moderation,
    @JsonProperty("t") String kind) {}
