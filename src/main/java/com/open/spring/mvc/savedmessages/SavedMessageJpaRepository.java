package com.open.spring.mvc.savedmessages;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface SavedMessageJpaRepository extends JpaRepository<SavedMessage, Long> {

    List<SavedMessage> findByPersonIdOrderBySavedAtDesc(Long personId);

    long countByPersonId(Long personId);

    Optional<SavedMessage> findByPersonIdAndChatTypeAndChatIdAndMessageId(Long personId, String chatType, Long chatId, String messageId);

    /** One statement, so removing never reads first (SQLite and its write lock). */
    @Modifying
    @Transactional
    @Query("DELETE FROM SavedMessage s WHERE s.personId = :personId AND s.chatType = :chatType "
            + "AND s.chatId = :chatId AND s.messageId = :messageId")
    int deleteOne(@Param("personId") Long personId, @Param("chatType") String chatType,
            @Param("chatId") Long chatId, @Param("messageId") String messageId);
}
