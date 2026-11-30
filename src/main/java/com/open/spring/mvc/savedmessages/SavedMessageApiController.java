package com.open.spring.mvc.savedmessages;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.open.spring.mvc.person.Person;
import com.open.spring.mvc.person.PersonJpaRepository;

import lombok.RequiredArgsConstructor;

/**
 * /dm's Saved list: the signed-in person's saved messages, newest first, and saving or
 * un-saving one. {type} is "dm" or "group", {chatId} the conversation or group id, and
 * {messageId} the message's id there. Pages' Messages saved-items.js calls these.
 */
@RestController
@RequestMapping("/api/chat/saved")
@RequiredArgsConstructor
public class SavedMessageApiController {

    private final SavedMessageService savedMessageService;
    private final PersonJpaRepository personRepository;

    @GetMapping
    public ResponseEntity<Object> list(@AuthenticationPrincipal UserDetails user) {
        Person person = currentPerson(user);
        if (person == null) {
            return unauthenticated();
        }
        List<Map<String, Object>> rows = savedMessageService.list(person).stream().map(SavedMessageApiController::view).toList();
        return ResponseEntity.ok(rows);
    }

    @PutMapping("/{type}/{chatId}/{messageId}")
    public ResponseEntity<Object> save(@AuthenticationPrincipal UserDetails user, @PathVariable String type,
            @PathVariable Long chatId, @PathVariable String messageId,
            @RequestBody(required = false) SavedMessageService.SaveRequest request) {
        Person person = currentPerson(user);
        if (person == null) {
            return unauthenticated();
        }
        try {
            return ResponseEntity.ok(view(savedMessageService.save(person, type, chatId, messageId, request)));
        } catch (IllegalArgumentException ex) {
            return new ResponseEntity<>(Map.of("error", ex.getMessage()), HttpStatus.BAD_REQUEST);
        } catch (IllegalStateException ex) {
            return new ResponseEntity<>(Map.of("error", ex.getMessage()), HttpStatus.CONFLICT);
        }
    }

    @DeleteMapping("/{type}/{chatId}/{messageId}")
    public ResponseEntity<Object> remove(@AuthenticationPrincipal UserDetails user, @PathVariable String type,
            @PathVariable Long chatId, @PathVariable String messageId) {
        Person person = currentPerson(user);
        if (person == null) {
            return unauthenticated();
        }
        savedMessageService.remove(person, type, chatId, messageId);
        return new ResponseEntity<>(HttpStatus.NO_CONTENT);
    }

    static Map<String, Object> view(SavedMessage saved) {
        return Map.of(
                "type", saved.getChatType(),
                "chatId", saved.getChatId(),
                "messageId", saved.getMessageId(),
                "excerpt", saved.getExcerpt() == null ? "" : saved.getExcerpt(),
                "senderName", saved.getSenderName() == null ? "" : saved.getSenderName(),
                "chatName", saved.getChatName() == null ? "" : saved.getChatName(),
                "savedAt", saved.getSavedAt() == null ? "" : saved.getSavedAt().toString());
    }

    private Person currentPerson(UserDetails user) {
        return user == null ? null : personRepository.findByUid(user.getUsername());
    }

    private static ResponseEntity<Object> unauthenticated() {
        return new ResponseEntity<>(Map.of("error", "User not authenticated"), HttpStatus.UNAUTHORIZED);
    }
}
