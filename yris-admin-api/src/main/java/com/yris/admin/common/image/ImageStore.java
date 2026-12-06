package com.yris.admin.common.image;

/**
 * 이미지 바이트를 넣고 <strong>최종 키를 돌려받는</strong> 창구.
 *
 * <p><strong>키를 완성하는 곳이 여기 하나다.</strong> 키는 콘텐츠 주소이고({@code FDH-9} SD-64) 해시가 바이트에서 나오므로, 키를 완성할 수
 * 있는 것은 바이트를 든 쪽뿐이다. 호출자는 <em>키 몸통</em>({@code cover/7/cover})만 정하고 반환값을 그대로 기록한다 — 스스로 조립하려 들면 해시
 * 규칙이 두 벌이 되고, 어긋나도 «업로드는 됐는데 못 찾는 객체»로만 드러난다.
 *
 * <p>인터페이스를 두는 것은 DIP가 아니라 <strong>테스트 수단</strong>이다({@code cross-database.md} §5-3 — 이 레포는 포트/어댑터를
 * 두지 않는다). 저장소 장애 분기(케이스 4)는 실물로 재현할 수단이 없어 가짜 구현으로 넣는 수밖에 없다.
 */
public interface ImageStore {

  /**
   * @param keyStem 확장자·해시 없는 키 몸통(예: {@code cover/7/cover})
   * @param bytes 올릴 원본 바이트
   * @param contentType 객체 메타데이터로 붙일 형식 — 키에 확장자가 없으므로 브라우저가 보는 형식이 이 값 하나로 정해진다
   * @return 해시 세그먼트까지 붙은 최종 키. 이 값이 {@code anime.cover_asset_key}에 적힌다
   * @throws ImageStoreException 업로드 실패
   */
  String put(String keyStem, byte[] bytes, String contentType);
}
