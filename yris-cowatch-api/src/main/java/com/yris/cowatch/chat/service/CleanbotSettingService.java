package com.yris.cowatch.chat.service;

import com.yris.cowatch.chat.dto.interdomain.command.UpdateCleanbotSettingCommand;
import com.yris.cowatch.chat.dto.interdomain.query.CleanbotSettingQuery;
import com.yris.cowatch.chat.dto.interdomain.result.CleanbotSettingResult;
import com.yris.cowatch.chat.entity.ChatUserSetting;
import com.yris.cowatch.chat.repository.ChatUserSettingRepository;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 클린챗 설정 — 방과 무관한 계정 단위 켜짐/꺼짐. 행이 없으면 켜짐이다.
 *
 * <p>판정은 이 설정을 보지 않는다(서버는 모두에게 같은 메시지를 보내고 가림은 익스텐션이 한다). 바꿔도 방·개인 큐로 알리지 않는다 — 익스텐션은 입장할 때 읽는다.
 */
@Service
public class CleanbotSettingService {

  private final ChatUserSettingRepository repository;

  public CleanbotSettingService(ChatUserSettingRepository repository) {
    this.repository = repository;
  }

  /**
   * 설정을 읽는다.
   *
   * @param query 설정 주인
   */
  @Transactional(readOnly = true)
  public CleanbotSettingResult get(CleanbotSettingQuery query) {
    return new CleanbotSettingResult(
        repository.findById(query.userId()).map(ChatUserSetting::isCleanbotEnabled).orElse(true));
  }

  /**
   * 설정을 저장한다 — 없으면 만들고 있으면 덮어쓴다. 같은 값이어도 변경 시각을 새로 남긴다.
   *
   * <p>행이 없는 사용자가 두 기기에서 같은 순간 처음 바꾸면 한쪽이 PK 충돌로 실패한다(5xx). 그쪽 익스텐션이 스위치를 되돌리고 안내하므로 다시 누르면 된다.
   *
   * @param command 설정 주인과 값
   * @return 저장한 값
   */
  @Transactional
  public CleanbotSettingResult update(UpdateCleanbotSettingCommand command) {
    Instant now = Instant.now();
    ChatUserSetting setting =
        repository
            .findById(command.userId())
            .orElseGet(() -> new ChatUserSetting(command.userId(), command.enabled(), now));
    setting.changeCleanbot(command.enabled(), now);
    repository.save(setting);
    return new CleanbotSettingResult(setting.isCleanbotEnabled());
  }
}
