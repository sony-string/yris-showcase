package com.yris.cowatch.chat.repository;

import com.yris.cowatch.chat.entity.ChatUserSetting;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/** 채팅 사용자 설정 행 — 계정 UID가 PK다. */
public interface ChatUserSettingRepository extends JpaRepository<ChatUserSetting, UUID> {}
