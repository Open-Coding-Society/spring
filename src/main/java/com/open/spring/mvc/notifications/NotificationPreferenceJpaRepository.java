package com.open.spring.mvc.notifications;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationPreferenceJpaRepository extends JpaRepository<NotificationPreference, Long> {

    Optional<NotificationPreference> findByPersonId(Long personId);

    /** Several people's rows at once: the chat statuses of a conversation's participants. */
    List<NotificationPreference> findByPersonIdIn(Collection<Long> personIds);
}
