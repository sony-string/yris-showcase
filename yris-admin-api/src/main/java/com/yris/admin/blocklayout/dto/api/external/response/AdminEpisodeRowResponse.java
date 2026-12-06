package com.yris.admin.blocklayout.dto.api.external.response;

/**
 * 어드민 회차 목록의 한 줄.
 *
 * <p><strong>미반영 여부에 해당하는 값이 없다.</strong> 어드민이 화면에서 만들어 두고 아직 반영하지 않은 예외는 서버에 없으므로, 「손대 둔 회차」 표시는
 * 화면이 자기 편집 상태를 이 목록 위에 덧칠해서 만든다.
 *
 * <p><strong>{@code publishStatus}는 작품 게시(FDH-183)가 더한 칸이다.</strong> 기존 여섯 칸의 이름·형태·순서는 그대로라 이 목록의
 * 기존 소비자가 깨지지 않는다. 회차 공개 상태를 두 화면이 같은 값으로 읽어야 하기 때문에 더한다(SD-10) — 게시 패널의 「이 회차 가리기」와 공개 상태 리스트가 같은
 * 사실을 말해야 한다.
 *
 * @param episodeId 회차 식별자
 * @param absoluteNumber 작품 통산 회차 번호 — 목록의 정렬 축이자 번호 직접 입력이 가리키는 값이다
 * @param seasonNumber 시즌 번호. 시즌이 없는 작품은 1이다
 * @param episodeNumber 시즌 내 회차 번호
 * @param title 회차 제목(한국어). {@code null}이면 소스가 제목을 주지 않았다
 * @param overridden 그 회차만의 구성이 지금 사용자에게 나가고 있는가
 * @param publishStatus 그 회차의 노출 상태({@code opened}·{@code closed}) — 게시본이 있는가와 <strong>다른
 *     축</strong>이다
 */
public record AdminEpisodeRowResponse(
    long episodeId,
    int absoluteNumber,
    int seasonNumber,
    int episodeNumber,
    String title,
    boolean overridden,
    String publishStatus) {}
