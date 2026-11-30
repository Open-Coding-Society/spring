package com.open.spring.mvc.savedmessages;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.open.spring.mvc.person.Person;

import lombok.RequiredArgsConstructor;

/**
 * Someone's saved messages. Every method takes the signed-in Person, so a list is only ever
 * its owner's. Saving the same message twice keeps the first save and answers it again.
 */
@Service
@RequiredArgsConstructor
public class SavedMessageService {

    /** The most messages one person keeps saved; Slack has no limit, but a table shouldn't grow without one. */
    public static final int MAX_SAVED = 500;

    private static final Pattern MESSAGE_ID = Pattern.compile("[A-Za-z0-9-]{1,64}");

    private final SavedMessageJpaRepository repository;
    private Clock clock = Clock.systemUTC();

    void useClockForTest(Clock fixed) {
        this.clock = fixed;
    }

    /** What a save sends with it: the words and who said them, as the page shows them. */
    public record SaveRequest(String excerpt, String senderName, String chatName) {
    }

    public static boolean isChatType(String type) {
        return "dm".equals(type) || "group".equals(type);
    }

    public static boolean isMessageId(String id) {
        return id != null && MESSAGE_ID.matcher(id).matches();
    }

    @Transactional(readOnly = true)
    public List<SavedMessage> list(Person person) {
        return repository.findByPersonIdOrderBySavedAtDesc(person.getId());
    }

    /**
     * Saves one message for {@code person}. Throws {@link IllegalArgumentException} for a type or
     * id that isn't one, and {@link IllegalStateException} when the list is full.
     */
    @Transactional(noRollbackFor = {IllegalArgumentException.class, IllegalStateException.class})
    public SavedMessage save(Person person, String chatType, Long chatId, String messageId, SaveRequest request) {
        if (!isChatType(chatType) || chatId == null || chatId <= 0 || !isMessageId(messageId)) {
            throw new IllegalArgumentException("Not a message that can be saved.");
        }
        Optional<SavedMessage> existing = repository.findByPersonIdAndChatTypeAndChatIdAndMessageId(
                person.getId(), chatType, chatId, messageId);
        if (existing.isPresent()) {
            return existing.get();
        }
        if (repository.countByPersonId(person.getId()) >= MAX_SAVED) {
            throw new IllegalStateException("You have " + MAX_SAVED + " saved messages. Remove some to save more.");
        }
        SavedMessage saved = new SavedMessage();
        saved.setPersonId(person.getId());
        saved.setChatType(chatType);
        saved.setChatId(chatId);
        saved.setMessageId(messageId);
        saved.setExcerpt(cut(request == null ? null : request.excerpt(), SavedMessage.MAX_EXCERPT));
        saved.setSenderName(cut(request == null ? null : request.senderName(), SavedMessage.MAX_NAME));
        saved.setChatName(cut(request == null ? null : request.chatName(), SavedMessage.MAX_NAME));
        saved.setSavedAt(clock.instant());
        try {
            return repository.save(saved);
        } catch (DataIntegrityViolationException raced) {
            // The same message saved twice at once (two tabs): the other save won.
            return repository.findByPersonIdAndChatTypeAndChatIdAndMessageId(person.getId(), chatType, chatId, messageId)
                    .orElseThrow(() -> raced);
        }
    }

    /** Removes one saved message; answers whether there was one. */
    public boolean remove(Person person, String chatType, Long chatId, String messageId) {
        if (!isChatType(chatType) || chatId == null || !isMessageId(messageId)) {
            return false;
        }
        return repository.deleteOne(person.getId(), chatType, chatId, messageId) > 0;
    }

    // Plain text only, cut to fit its column; the page shows it with textContent.
    static String cut(String value, int max) {
        if (value == null) {
            return null;
        }
        String flat = value.replaceAll("\\s+", " ").strip();
        if (flat.isEmpty()) {
            return null;
        }
        return flat.length() <= max ? flat : flat.substring(0, max - 1) + "…";
    }
}
