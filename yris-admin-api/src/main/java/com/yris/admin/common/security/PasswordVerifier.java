package com.yris.admin.common.security;

/**
 * 입력 비밀번호가 저장된 해시와 맞는지만 판정한다.
 *
 * <p>해시를 만드는 메서드가 없는 것이 계약이다 — 계정 등록은 운영자가 레포 밖에서 하고 앱에는 해시를 생성할 경로가 없다.
 */
public interface PasswordVerifier {

  /**
   * @param rawPassword 사용자가 입력한 평문
   * @param storedHash 계정 표에 저장된 해시. 형식이 깨졌으면 예외가 아니라 불일치로 떨어진다 — 예외로 새면 그 계정이 존재한다는 사실이 응답에 드러난다
   */
  boolean matches(String rawPassword, String storedHash);
}
