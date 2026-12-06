package com.yris.admin.anime.dto.interdomain.command;

/**
 * 커버 업로드 입력.
 *
 * <p>바이트를 통째로 든다. 스트림을 넘기면 «누가 언제 닫는가»가 계층을 넘어 흩어지고, 해시를 뜨려면 어차피 전량을 읽어야 한다 — 상한이 5MB라 그 값을 메모리에 드는
 * 것이 문제 되지 않는다.
 *
 * <p>선언된 형식({@code Content-Type})을 담지 않는 것은 <strong>믿지 않기 때문</strong>이다. 실제 형식은 service가 바이트에서 다시
 * 판정한다.
 */
public record UploadCoverCommand(Long animeId, byte[] bytes) {}
